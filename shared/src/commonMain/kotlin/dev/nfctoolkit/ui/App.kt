package dev.nfctoolkit.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Contactless
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** System back (Android). No-op on iOS, where screens use their top-bar back button. */
@Composable
expect fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit)

@Composable
fun App(services: PlatformServices) {
    val scope = rememberCoroutineScope()
    val state = remember(services) { AppState(services.nfc, services.store, scope) }

    NfcTheme {
        PlatformBackHandler(enabled = state.stack.isNotEmpty()) { state.pop() }
        Box(Modifier.fillMaxSize()) {
            MainScaffold(state)

            val top = state.stack.lastOrNull()
            AnimatedContent(
                targetState = top,
                transitionSpec = {
                    if (targetState != null && (initialState == null || state.stack.size > 1)) {
                        (slideInHorizontally { it / 3 } + fadeIn()) togetherWith fadeOut()
                    } else {
                        fadeIn() togetherWith (slideOutHorizontally { it / 3 } + fadeOut())
                    }
                },
                label = "screens",
            ) { screen ->
                when (screen) {
                    is Screen.EditRecord -> RecordEditorScreen(state, screen)
                    is Screen.TagDetail -> TagDetailScreen(state, screen)
                    is Screen.Memory -> MemoryScreen(state, screen)
                    Screen.Templates -> TemplatesScreen(state)
                    null -> Spacer(Modifier)
                }
            }

            SnackbarHost(
                state.snackbar,
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = if (top == null) 80.dp else 8.dp),
            )
        }

        if (state.scanPrompt != null && !state.providesScanUi) {
            ScanSheet(state.scanPrompt!!, onCancel = state::cancelScan)
        }
    }
}

@Composable
private fun MainScaffold(state: AppState) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                Tab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = state.tab == tab,
                        onClick = { state.tab = tab },
                        icon = {
                            Icon(
                                when (tab) {
                                    Tab.Read -> Icons.Outlined.Contactless
                                    Tab.Write -> Icons.Outlined.EditNote
                                    Tab.Tools -> Icons.Outlined.Build
                                    Tab.History -> Icons.Outlined.History
                                },
                                contentDescription = null,
                            )
                        },
                        label = { Text(tab.label) },
                    )
                }
            }
        },
    ) { padding ->
        // Each tab keeps its own scroll position.
        val scrolls = Tab.entries.associateWith { rememberScrollState() }
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxWidth()
                    .verticalScroll(scrolls.getValue(state.tab))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                when (state.tab) {
                    Tab.Read -> ReadScreen(state)
                    Tab.Write -> WriteScreen(state)
                    Tab.Tools -> ToolsScreen(state)
                    Tab.History -> HistoryScreen(state)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScaffold(
    title: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = actions,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).imePadding(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                content()
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/** In-app "ready to scan" sheet, used where the OS has no scanning UI of its own (Android). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScanSheet(prompt: String, onCancel: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onCancel,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Ready to scan", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(8.dp))
            PulseRings(Icons.Outlined.Contactless, size = 180.dp)
            Text(prompt, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            Text(
                "Hold the tag against the back of the phone, near the camera, until it vibrates.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(20.dp))
            OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
        }
    }
}
