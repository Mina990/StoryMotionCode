package com.storymotion.app.ui.readergate

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.storymotion.app.R
import com.storymotion.app.data.remote.NetworkConnectivityChecker
import com.storymotion.app.data.session.ReadyStorySession
import com.storymotion.app.data.session.SessionPreparationState
import com.storymotion.app.data.session.SessionVerificationState
import com.storymotion.app.data.session.StorySessionManager
import com.storymotion.app.model.IntegrityCoverage
import com.storymotion.app.ui.theme.CardSurface
import com.storymotion.app.ui.theme.MidnightBottom
import com.storymotion.app.ui.theme.MidnightTop
import com.storymotion.app.ui.theme.RoyalGold
import com.storymotion.app.ui.theme.SuccessGreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ReaderEntryGateScreen(
    sessionId: String,
    currentUserId: String,
    sessionManager: StorySessionManager,
    connectivityChecker: NetworkConnectivityChecker,
    onCloseAndReturn: () -> Unit,
    onConnectivityLostToLibrary: () -> Unit = onCloseAndReturn,
    onCleanupPending: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prepState by sessionManager.state.collectAsStateWithLifecycle()
    val isOnline by connectivityChecker.observeConnectivity()
        .collectAsStateWithLifecycle(initialValue = connectivityChecker.isOnlineNow())
    var isClosing by remember(sessionId) { mutableStateOf(false) }
    var verificationState by remember(sessionId, currentUserId) {
        mutableStateOf<SessionVerificationState>(SessionVerificationState.Checking)
    }

    fun triggerUnifiedClose(offlineLost: Boolean) {
        if (isClosing) return
        isClosing = true
        scope.launch {
            val clearResult = sessionManager.closeSession(
                sessionId = sessionId,
                expectedOwnerUid = currentUserId.ifBlank { null }
            )
            withContext(Dispatchers.Main.immediate) {
                if (!clearResult.allCleaned) {
                    onCleanupPending()
                }
                if (offlineLost) {
                    onConnectivityLostToLibrary()
                } else {
                    onCloseAndReturn()
                }
            }
        }
    }

    val activeSession: ReadyStorySession? = prepState.sessionForIdOrNull(sessionId)
        ?.takeIf { currentUserId.isBlank() || it.ownerUid == currentUserId }
    val activeSessionId = activeSession?.sessionId

    LaunchedEffect(sessionId, currentUserId, activeSessionId) {
        if (activeSessionId == null) {
            verificationState = SessionVerificationState.Invalid(
                sessionId = sessionId,
                missingFiles = listOf("session_unavailable")
            )
            return@LaunchedEffect
        }
        verificationState = SessionVerificationState.Checking
        val owner = currentUserId.ifBlank { null }
        verificationState = sessionManager.verifySessionFilesOnIo(
            sessionId = sessionId,
            expectedOwnerUid = owner
        )
    }

    LaunchedEffect(isOnline, prepState, isClosing) {
        if (isClosing) return@LaunchedEffect
        val isConnectivityLostState = prepState is SessionPreparationState.ConnectivityLost
        val activeSessionOfflineAllowed = prepState is SessionPreparationState.Active &&
            (prepState as SessionPreparationState.Active).session.sessionId == sessionId
        if (isConnectivityLostState || (!isOnline && !activeSessionOfflineAllowed)) {
            triggerUnifiedClose(offlineLost = true)
        }
    }

    BackHandler(enabled = !isClosing) {
        triggerUnifiedClose(offlineLost = false)
    }

    val isClosingOrClosedState = isClosing ||
        (prepState is SessionPreparationState.Closing && (prepState as SessionPreparationState.Closing).sessionId == sessionId) ||
        (prepState is SessionPreparationState.Closed && (prepState as SessionPreparationState.Closed).sessionId == sessionId)
    val isCheckingVerification = activeSession != null && verificationState is SessionVerificationState.Checking
    val isVerifiedSession = activeSession != null &&
        verificationState is SessionVerificationState.Verified &&
        (verificationState as SessionVerificationState.Verified).sessionId == sessionId

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MidnightBottom,
        contentWindowInsets = WindowInsets.safeDrawing
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(MidnightTop, MidnightBottom)))
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                when {
                    isClosingOrClosedState -> {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = CardSurface),
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("reader_gate_closing_card")
                        ) {
                            Row(
                                modifier = Modifier.padding(20.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(
                                    color = RoyalGold,
                                    strokeWidth = 2.5.dp,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = stringResource(R.string.reader_gate_closing),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    isCheckingVerification -> {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = CardSurface),
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("reader_gate_checking_card")
                        ) {
                            Row(
                                modifier = Modifier.padding(20.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(
                                    color = RoyalGold,
                                    strokeWidth = 2.5.dp,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = stringResource(R.string.reader_gate_checking),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    !isVerifiedSession -> {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.14f)),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("reader_gate_blocked_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(R.string.reader_gate_blocked_title),
                                        style = MaterialTheme.typography.titleLarge,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                                Text(
                                    text = stringResource(R.string.reader_gate_blocked_body),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Button(
                                    onClick = { triggerUnifiedClose(offlineLost = false) },
                                    enabled = !isClosing,
                                    colors = ButtonDefaults.buttonColors(containerColor = RoyalGold),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("reader_gate_blocked_exit_button")
                                ) {
                                    Text(stringResource(R.string.close))
                                }
                            }
                        }
                    }

                    else -> {
                        Surface(
                            color = RoyalGold.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.reader_gate_phase_badge),
                                style = MaterialTheme.typography.labelLarge,
                                color = RoyalGold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }

                        Text(
                            text = activeSession.storySummary.title,
                            style = MaterialTheme.typography.displaySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        if (!isOnline && prepState is SessionPreparationState.Active) {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = RoyalGold.copy(alpha = 0.14f)),
                                border = BorderStroke(1.dp, RoyalGold.copy(alpha = 0.55f)),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("reader_gate_offline_continuation_banner")
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CloudOff,
                                        contentDescription = null,
                                        tint = RoyalGold
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = stringResource(R.string.reader_gate_offline_continuation),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }

                        Card(
                            colors = CardDefaults.cardColors(containerColor = CardSurface),
                            border = BorderStroke(1.dp, SuccessGreen.copy(alpha = 0.55f)),
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("reader_gate_ready_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.VerifiedUser,
                                        contentDescription = null,
                                        tint = SuccessGreen,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(R.string.reader_gate_title),
                                        style = MaterialTheme.typography.titleLarge,
                                        color = SuccessGreen
                                    )
                                }

                                val coverageText = when (activeSession.integrityCoverage) {
                                    IntegrityCoverage.FULL_PER_ASSET_SHA256 -> stringResource(R.string.reader_gate_integrity_full)
                                    IntegrityCoverage.PARTIAL_V2_LEGACY -> stringResource(R.string.reader_gate_integrity_v2)
                                    IntegrityCoverage.UNHASHED_V1_LEGACY -> stringResource(R.string.reader_gate_integrity_v1)
                                }
                                Text(
                                    text = coverageText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = stringResource(R.string.reader_gate_deferred_note),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "Session ID: ${activeSession.sessionId}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "Schema: v${activeSession.manifest.schemaVersion} • Pages: ${activeSession.pagePrimaryFiles.size} • SFX Assets: ${activeSession.sfxFiles.size} • Total Verified: ${Formatter.formatShortFileSize(context, activeSession.totalVerifiedBytes)}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "Cache Path: cacheDir/story_sessions/${activeSession.sessionId}/",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = RoyalGold
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = { triggerUnifiedClose(offlineLost = false) },
                            enabled = !isClosing,
                            border = BorderStroke(1.dp, RoyalGold),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("reader_gate_close_button")
                        ) {
                            Text(
                                text = stringResource(R.string.reader_gate_close_story),
                                color = RoyalGold
                            )
                        }
                    }
                }
            }
        }
    }
}
