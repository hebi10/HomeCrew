package com.hebi.homecrew.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hebi.homecrew.data.cloud.*
import com.hebi.homecrew.ui.theme.ThemeMode
import com.hebi.homecrew.ui.theme.LocalHomeCrewColors
import java.util.UUID
import androidx.compose.ui.platform.LocalContext
import com.hebi.homecrew.R
import com.hebi.homecrew.data.auth.HomeCrewAuthSession
import com.hebi.homecrew.data.auth.homeCrewGoogleSignIn

internal val LocalSharedSpaceLauncher = staticCompositionLocalOf<((String) -> Unit)?> { null }
internal val LocalInSharedHome = staticCompositionLocalOf { false }

/** Never restore a shared navigation stack from an earlier session or substitute local records. */
@Composable
internal fun HomeCrewSpaces(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    local: @Composable () -> Unit
) {
    val context = LocalContext.current.applicationContext
    val provider = homeCrewGoogleSignIn
    if (provider == null || !context.resources.getBoolean(R.bool.homecrew_shared_households_preview)) {
        local()
        return
    }
    var route by remember { mutableStateOf<String?>(null) }
    val open = remember { { page: String -> route = page } }
    val requested = route
    if (requested == null) {
        CompositionLocalProvider(LocalSharedSpaceLauncher provides open) { local() }
        return
    }
    val session by remember(provider, context) { provider.observeSession(context) }
        .collectAsState(initial = HomeCrewAuthSession.Restoring)
    val uid = (session as? HomeCrewAuthSession.SignedIn)?.user?.uid
    val gateway = remember(uid) { uid?.let { homeCrewSharedHouseholdGateway(context, it) } }
    var busy by remember { mutableStateOf(false) }
    val close: () -> Unit = { if (!busy) route = null }
    BackHandler(onBack = close)
    key(uid) {
        var selected by remember { mutableStateOf<SharedHouseholdSummary?>(null) }
        val home = selected
        val visit = remember(home?.id) { UUID.randomUUID().toString() }
        when {
            session == HomeCrewAuthSession.Restoring -> SpaceMessage("로그인 정보를 확인하고 있어요.", close)
            requested == "account" || gateway == null || uid == null -> {
                Surface(Modifier.fillMaxSize(), color = LocalHomeCrewColors.current.background) {
                    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextButton(onClick = close, enabled = !busy) { Text("이 기기로 돌아가기") }
                        Text(if (uid == null) "Google 계정으로 함께하기" else "내 계정",
                            style = MaterialTheme.typography.headlineSmall)
                        Text("공동 집의 일정과 완료 기록은 승인된 구성원에게 보여요. 기존 기기 기록은 그대로 남아요.")
                        if (uid != null && gateway == null) Text("공유 서버 설정을 확인할 수 없어요. 시험용 앱과 계정을 확인해 주세요.")
                        CompositionLocalProvider(LocalSharedSpaceLauncher provides open) {
                            HomeCrewGoogleAccountSetting(provider) { busy = it }
                        }
                    }
                }
            }
            home == null -> {
                LaunchedEffect(Unit) { busy = false }
                Surface(Modifier.fillMaxSize(), color = LocalHomeCrewColors.current.background) {
                    HomeCrewSharedHouseholdsDialog(gateway, uid, onSelectHousehold = {
                        route = "list"
                        selected = it
                    }, initialPage = requested, onClose = close)
                }
            }
            else -> key(visit) {
                CompositionLocalProvider(LocalInSharedHome provides true) {
                    HomeCrewSharedWorkspace(gateway, uid, home, themeMode,
                        onCycleTheme = {
                            onThemeModeChange(ThemeMode.entries[(themeMode.ordinal + 1) % ThemeMode.entries.size])
                        },
                        onManage = { selected = null },
                        onAccount = { selected = null; route = "account" },
                        onLocal = close)
                }
            }
        }
    }
}

@Composable
internal fun SpaceMessage(message: String, onLocal: () -> Unit, onRetry: (() -> Unit)? = null) {
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(message, style = MaterialTheme.typography.titleMedium)
        if (onRetry == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else Button(onClick = onRetry) { Text("다시 연결") }
        TextButton(onClick = onLocal) { Text("이 기기로 돌아가기") }
    }
}
