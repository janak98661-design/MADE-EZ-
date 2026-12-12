package com.example.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.model.ChatMessage
import com.example.model.ChatMode
import com.example.model.MessageRole
import com.example.ui.components.AssistantMessageBubble
import com.example.ui.components.HelloEmptyState
import com.example.ui.components.MadeEzComposerBar
import com.example.ui.components.MadeEzDrawerContent
import com.example.ui.components.MadeEzSettingsDialog
import com.example.ui.components.MeMonogram
import com.example.ui.components.MedicalInfoBanner
import com.example.ui.components.PastChatVerticalRail
import com.example.ui.components.ThinkingIndicatorRow
import com.example.ui.components.UserMessageBubble
import kotlinx.coroutines.launch

@Composable
fun MadeEzApp(viewModel: MadeEzViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val snackbarHostState = remember { SnackbarHostState() }

    val isDarkTheme by viewModel.isDarkTheme.collectAsStateWithLifecycle()
    val activeMode by viewModel.activeMode.collectAsStateWithLifecycle()
    val sessions by viewModel.sessions.collectAsStateWithLifecycle()
    val activeSessionId by viewModel.activeSessionId.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val pendingAttachments by viewModel.pendingAttachments.collectAsStateWithLifecycle()
    val isGenerating by viewModel.isGenerating.collectAsStateWithLifecycle()
    val streamingChunk by viewModel.streamingChunk.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()

    var promptText by remember { mutableStateOf("") }
    var showSettingsDialog by remember { mutableStateOf(false) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.addPhotoAttachment(uri)
        }
    }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.addDocumentAttachment(uri)
        }
    }

    val voiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull().orEmpty().trim()
            if (spoken.isNotEmpty()) {
                promptText = if (promptText.isBlank()) spoken else "$promptText $spoken"
            }
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(messages.size, streamingChunk?.text, isGenerating) {
        val totalItems = messages.size + if (isGenerating) 1 else 0
        if (totalItems > 0) {
            listState.animateScrollToItem(totalItems - 1)
        }
    }

    fun copyToClipboard(text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Made EZ AI", text))
        scope.launch {
            snackbarHostState.showSnackbar(context.getString(R.string.copied_to_clipboard))
        }
    }

    BackHandler(enabled = drawerState.isOpen) {
        scope.launch { drawerState.close() }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            MadeEzDrawerContent(
                activeMode = activeMode,
                sessions = sessions,
                activeSessionId = activeSessionId,
                isDarkTheme = isDarkTheme,
                onCloseDrawer = { scope.launch { drawerState.close() } },
                onNewChat = { viewModel.createNewChat() },
                onSelectMode = { viewModel.selectMode(it) },
                onSelectSession = { viewModel.selectSession(it) },
                onDeleteSession = { viewModel.deleteSession(it) },
                onExportChat = {
                    val md = viewModel.buildExportMarkdown()
                    if (md == null) {
                        scope.launch {
                            snackbarHostState.showSnackbar(context.getString(R.string.no_chats_export))
                        }
                    } else {
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/markdown"
                            putExtra(Intent.EXTRA_SUBJECT, "Made EZ AI Chat Export")
                            putExtra(Intent.EXTRA_TEXT, md)
                        }
                        context.startActivity(Intent.createChooser(shareIntent, "Export Made EZ AI Chat"))
                    }
                },
                onClearChat = {
                    viewModel.clearActiveChat()
                    scope.launch {
                        snackbarHostState.showSnackbar(context.getString(R.string.chat_cleared))
                    }
                },
                onToggleTheme = { viewModel.toggleTheme() },
                onOpenInfoDialog = {
                    scope.launch { drawerState.close() }
                    showSettingsDialog = true
                }
            )
        }
    ) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = {
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier.navigationBarsPadding()
                )
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                PastChatVerticalRail(
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                    modifier = Modifier
                        .fillMaxHeight()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .imePadding()
                ) {
                    // Transparent "ME" Background Watermark
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        MeMonogram(
                            modifier = Modifier
                                .size(width = 250.dp, height = 200.dp)
                                .alpha(if (messages.isEmpty() && !isGenerating) 0.08f else 0.035f),
                            color = MaterialTheme.colorScheme.onBackground,
                            strokeRatio = 0.11f
                        )
                    }

                    Column(modifier = Modifier.fillMaxSize()) {
                        // Top Header Bar
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                IconButton(
                                    onClick = { viewModel.createNewChat() },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("top_new_chat_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.EditNote,
                                        contentDescription = stringResource(R.string.new_chat),
                                        tint = MaterialTheme.colorScheme.onBackground,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { showSettingsDialog = true },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("top_settings_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Tune,
                                        contentDescription = stringResource(R.string.settings_title),
                                        tint = MaterialTheme.colorScheme.onBackground,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }

                                // Mode Switch Pill (Study Mode <-> Medical Info)
                                Surface(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable {
                                            val next = if (activeMode == ChatMode.STUDY) {
                                                ChatMode.MEDICAL_INFO
                                            } else {
                                                ChatMode.STUDY
                                            }
                                            viewModel.selectMode(next)
                                        }
                                        .testTag("active_mode_pill"),
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.onBackground.copy(
                                        alpha = if (activeMode == ChatMode.MEDICAL_INFO) 0.16f else 0.09f
                                    )
                                ) {
                                    Text(
                                        text = activeMode.displayName,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onBackground,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }

                            // Top-Right: ME Monogram + "made ez ai"
                            Column(
                                horizontalAlignment = Alignment.End,
                                modifier = Modifier.padding(end = 6.dp)
                            ) {
                                MeMonogram(
                                    modifier = Modifier.size(width = 30.dp, height = 22.dp),
                                    color = MaterialTheme.colorScheme.onBackground,
                                    strokeRatio = 0.13f
                                )
                                Text(
                                    text = stringResource(R.string.brand_name_lower),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        letterSpacing = 0.8.sp
                                    ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (activeMode == ChatMode.MEDICAL_INFO) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 2.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                MedicalInfoBanner()
                            }
                        }

                        // Real Error Banner (transparent propagation when Gemini/AppCheck fails)
                        errorMessage?.let { err ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { viewModel.dismissError() }
                                    .border(
                                        1.dp,
                                        MaterialTheme.colorScheme.error.copy(alpha = 0.6f),
                                        RoundedCornerShape(12.dp)
                                    )
                                    .testTag("ai_error_banner"),
                                color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ErrorOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = err,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                                        color = MaterialTheme.colorScheme.onBackground,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        // Center Chat / Hello Area
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            if (messages.isEmpty() && !isGenerating) {
                                HelloEmptyState(modifier = Modifier.fillMaxSize())
                            } else {
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .widthIn(max = 680.dp),
                                    contentPadding = PaddingValues(
                                        horizontal = 16.dp,
                                        vertical = 12.dp
                                    ),
                                    verticalArrangement = Arrangement.spacedBy(16.dp)
                                ) {
                                    items(messages, key = { it.id }) { msg ->
                                        if (msg.role == MessageRole.USER) {
                                            UserMessageBubble(message = msg)
                                        } else {
                                            AssistantMessageBubble(
                                                message = msg,
                                                onCopy = ::copyToClipboard,
                                                onRetry = if (!isGenerating) {
                                                    { viewModel.retryAssistantMessage(msg) }
                                                } else null
                                            )
                                        }
                                    }

                                    if (isGenerating) {
                                        item(key = "streaming_or_thinking") {
                                            val chunk = streamingChunk
                                            if (chunk == null || chunk.text.isBlank()) {
                                                ThinkingIndicatorRow()
                                            } else {
                                                AssistantMessageBubble(
                                                    message = ChatMessage(
                                                        id = -1L,
                                                        sessionId = activeSessionId.orEmpty(),
                                                        role = MessageRole.ASSISTANT,
                                                        content = chunk.text,
                                                        sources = chunk.sources,
                                                        searchSuggestionsHtml = chunk.searchSuggestionsHtml
                                                    ),
                                                    onCopy = ::copyToClipboard,
                                                    onRetry = null
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Bottom Composer Bar
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            MadeEzComposerBar(
                                promptText = promptText,
                                onPromptChange = { promptText = it },
                                activeMode = activeMode,
                                pendingAttachments = pendingAttachments,
                                isGenerating = isGenerating,
                                onRemoveAttachment = { viewModel.removeAttachment(it) },
                                onPickPhoto = {
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                onPickDocument = {
                                    documentPickerLauncher.launch(
                                        arrayOf(
                                            "application/pdf",
                                            "text/plain",
                                            "text/markdown",
                                            "text/csv",
                                            "application/json",
                                            "*/*"
                                        )
                                    )
                                },
                                onVoiceInput = {
                                    val speechIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                        putExtra(
                                            RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                            RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                                        )
                                        putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to Made EZ AI")
                                    }
                                    try {
                                        voiceLauncher.launch(speechIntent)
                                    } catch (_: ActivityNotFoundException) {
                                        scope.launch {
                                            snackbarHostState.showSnackbar(
                                                context.getString(R.string.voice_not_available)
                                            )
                                        }
                                    }
                                },
                                onSend = {
                                    val outgoing = promptText
                                    promptText = ""
                                    viewModel.sendMessage(outgoing)
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSettingsDialog) {
        MadeEzSettingsDialog(
            activeMode = activeMode,
            isDarkTheme = isDarkTheme,
            onSelectMode = { viewModel.selectMode(it) },
            onToggleTheme = { viewModel.toggleTheme() },
            onDismiss = { showSettingsDialog = false }
        )
    }
}
