package com.hebi.homecrew.data.local

import android.os.SystemClock
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hebi.homecrew.ui.screens.summaryFor
import com.hebi.homecrew.ui.screens.tasksForDay
import java.io.File
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeCrewHistoryTimingTest {
    @Test
    fun readAndCompleteWithOneYearOfHistory() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = "history-qa-${UUID.randomUUID()}.db"
        val today = LocalDate.of(2026, 12, 12)
        val first = today.minusDays(364).toEpochDay()
        val definitions = List(28) { index ->
            ChoreDefinitionEntity(
                id = "qa-$index", name = "검증 $index", category = "청소", defaultOwner = "나",
                repeatLabel = "매일", points = 1, scheduledTime = "09:00", description = "",
                startEpochDay = first, repeatMode = "DAILY", weekdayMask = 0,
                repeatIntervalDays = 2, assignmentMode = "FIXED",
                createdAtEpochMillis = 1, updatedAtEpochMillis = 1
            )
        }
        val occurrences = List(10_000) { index ->
            val day = today.toEpochDay() - index % 365
            val key = definitions[index / 365].id
            ChoreOccurrenceEntity("$key-$day", key, day, "나", workloadPoints = 1)
        }
        fun open() = Room.databaseBuilder(context, HomeCrewDatabase::class.java, file).build()
        var db = open()
        try {
            db.chores().seedOnce(
                definitions, definitions.map { ChoreAssignmentMemberEntity(it.id, 0, "나") }, occurrences
            )
            db.close()
            db = open()
            val repository = HomeCrewRoomRepository(db.chores())
            val samples = mutableListOf<Long>()
            val updates = Channel<HomeCrewSnapshot>(Channel.UNLIMITED)
            val start = SystemClock.elapsedRealtime()
            val observer = launch { repository.observe().collect { updates.send(it) } }
            try {
                withTimeout(90_000) {
                    val initial = updates.receive()
                    val tasks = tasksForDay(initial.chores, today)
                    val summary = summaryFor(tasks)
                    samples.add(SystemClock.elapsedRealtime() - start)
                    assertEquals(10_000, initial.chores.size)
                    assertEquals(28, summary.total)
                    assertEquals(0, summary.completed)
                    tasks.take(5).forEachIndexed { index, task ->
                        val before = SystemClock.elapsedRealtime()
                        repository.toggleCompleted(task.id, "나")
                        var snapshot = updates.receive()
                        while (snapshot.chores.none { it.id == task.id && it.completed }) {
                            snapshot = updates.receive()
                        }
                        val refreshed = summaryFor(tasksForDay(snapshot.chores, today))
                        samples.add(SystemClock.elapsedRealtime() - before)
                        assertEquals(index + 1, refreshed.completed)
                        assertEquals(10_000, snapshot.chores.size)
                    }
                }
            } finally {
                observer.cancelAndJoin()
                updates.cancel()
            }
            // Room observation and day summary only. These numbers do not include rendering.
            val folder = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")
            if (!folder.isNullOrBlank()) {
                File(folder).mkdirs()
                File(folder, "history-timings.csv").writeText(
                    "rows,first_ms,done1_ms,done2_ms,done3_ms,done4_ms,done5_ms\n" +
                        "10000," + samples.joinToString(",") + "\n"
                )
            }
        } finally {
            db.close()
            context.deleteDatabase(file)
        }
    }
}
