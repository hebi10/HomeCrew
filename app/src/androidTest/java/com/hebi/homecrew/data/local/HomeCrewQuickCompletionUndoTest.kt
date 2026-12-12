package com.hebi.homecrew.data.local

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hebi.homecrew.ui.setup.HouseholdSetup
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeCrewQuickCompletionUndoTest {
    @Test
    fun undoRestoresSkippedOccurrenceWithoutChangingAnotherCompletion() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, HomeCrewDatabase::class.java).build()
        try {
            val dao = database.chores()
            val repository = HomeCrewRoomRepository(dao)
            val today = LocalDate.of(2026, 12, 1) // Tuesday is a scheduled recycling day.
            repository.initializeIfNeeded(
                HouseholdSetup("우리 집", listOf("나", "지민"), "나", listOf("dishes", "recycle")),
                today
            )
            val todaysChores = repository.snapshot().chores.filter { it.date == today }
            val dishes = todaysChores.single { it.definition.id == "dishes" }
            val recycle = todaysChores.single { it.definition.id == "recycle" }
            repository.toggleSkipped(dishes.id, "외출")
            val skipped = dao.findOccurrence(dishes.id)

            val change = repository.toggleCompletedWithUndo(dishes.id, "지민")
            repository.toggleCompleted(recycle.id, "나")
            assertEquals("지민", dao.findOccurrence(dishes.id)?.completedBy)
            assertTrue(repository.undoCompletion(change))
            assertEquals(skipped, dao.findOccurrence(dishes.id))
            assertEquals("나", dao.findOccurrence(recycle.id)?.completedBy)

            val laterChange = repository.toggleCompletedWithUndo(dishes.id, "지민")
            repository.toggleCompleted(dishes.id, "나")
            repository.toggleCompleted(dishes.id, "나")
            assertFalse(repository.undoCompletion(laterChange))
            assertEquals("나", dao.findOccurrence(dishes.id)?.completedBy)
        } finally {
            database.close()
        }
    }
}
