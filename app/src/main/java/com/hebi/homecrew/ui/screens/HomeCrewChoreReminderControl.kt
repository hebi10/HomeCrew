package com.hebi.homecrew.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.core.content.ContextCompat
import com.hebi.homecrew.reminder.HomeCrewChoreReminders
import com.hebi.homecrew.reminder.canNotifyChores
import com.hebi.homecrew.ui.theme.LocalHomeCrewColors

@Composable
internal fun ChoreReminderControl(definition: ChoreDefinition) {
    val context = LocalContext.current.applicationContext
    val palette = LocalHomeCrewColors.current
    var enabled by remember(definition.id) {
        mutableStateOf(definition.id in HomeCrewChoreReminders.selected(context))
    }
    var denied by remember(definition.id) { mutableStateOf(enabled && !canNotifyChores(context)) }
    fun update(value: Boolean) {
        denied = value && !canNotifyChores(context)
        enabled = value && !denied
        HomeCrewChoreReminders.set(context, definition.id, enabled)
    }
    val requestPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) update(true) else denied = true
    }
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("예정 시각 알림 · ${definition.time}", modifier = Modifier.weight(1f))
            Switch(
                checked = enabled,
                onCheckedChange = { value ->
                    if (value && Build.VERSION.SDK_INT >= 33 &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED
                    ) requestPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else update(value)
                },
                modifier = Modifier.semantics { contentDescription = "이 집안일 예정 시각 알림" }
            )
        }
        Text(
            if (denied) "Android 설정에서 HomeCrew 알림을 허용해 주세요."
            else "이 기기에서 예정 시각 이후 2시간 안에 남은 일만 한 번 알려드립니다. 절전 설정에 따라 알림이 늦거나 생략될 수 있습니다.",
            color = if (denied) palette.warning else palette.muted, style = MaterialTheme.typography.bodySmall
        )
    }
}
