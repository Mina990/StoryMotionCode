package com.storymotion.app.ui.settings

import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.storymotion.app.BuildConfig
import com.storymotion.app.R
import com.storymotion.app.data.local.AppLanguage
import com.storymotion.app.data.remote.CoilImageLoaderProvider
import com.storymotion.app.ui.theme.CardSurface
import com.storymotion.app.ui.theme.ElevatedSurface
import com.storymotion.app.ui.theme.MidnightBottom
import com.storymotion.app.ui.theme.MidnightTop
import com.storymotion.app.ui.theme.RoyalGold
import com.storymotion.app.ui.theme.SubtleBorder
import com.storymotion.app.ui.theme.SuccessGreen
import kotlin.math.roundToInt

private enum class InfoDialogType {
    NONE,
    PRIVACY,
    TERMS,
    ABOUT
}

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onLocaleChanged: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var showSignOutConfirm by remember { mutableStateOf(false) }
    var infoDialog by remember { mutableStateOf(InfoDialogType.NONE) }

    LaunchedEffect(Unit) {
        viewModel.refreshCacheStats()
    }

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
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("settings_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back_to_library),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.settings_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = RoyalGold
                    )
                }

                if (uiState.feedback != PrefSyncFeedback.NONE) {
                    val feedbackText = when (uiState.feedback) {
                        PrefSyncFeedback.SAVED -> stringResource(R.string.settings_prefs_saved)
                        PrefSyncFeedback.ERROR -> stringResource(R.string.settings_prefs_error)
                        PrefSyncFeedback.CACHE_CLEARED -> stringResource(R.string.settings_clear_inactive_done)
                        PrefSyncFeedback.NONE -> ""
                    }
                    val isError = uiState.feedback == PrefSyncFeedback.ERROR
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (isError) MaterialTheme.colorScheme.error.copy(alpha = 0.14f)
                            else SuccessGreen.copy(alpha = 0.14f)
                        ),
                        border = BorderStroke(1.dp, if (isError) MaterialTheme.colorScheme.error else SuccessGreen),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = feedbackText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = viewModel::dismissFeedback) {
                                Text(stringResource(R.string.close))
                            }
                        }
                    }
                }

                // 1. Account Section
                SettingsSectionCard(title = stringResource(R.string.settings_section_account)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (!uiState.photoUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = ImageRequest.Builder(context)
                                    .data(uiState.photoUrl)
                                    .diskCachePolicy(CachePolicy.DISABLED)
                                    .build(),
                                imageLoader = CoilImageLoaderProvider.get(context),
                                contentDescription = stringResource(R.string.cd_user_avatar),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(CircleShape)
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(CircleShape)
                                    .background(ElevatedSurface),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Person,
                                    contentDescription = stringResource(R.string.cd_user_avatar),
                                    tint = RoyalGold
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = uiState.displayName,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = uiState.email,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    OutlinedButton(
                        onClick = { showSignOutConfirm = true },
                        enabled = !uiState.isSigningOut,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("settings_sign_out_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Logout,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.sign_out),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }

                // 2. Language Section
                SettingsSectionCard(title = stringResource(R.string.settings_section_language)) {
                    LanguageRadioRow(
                        label = stringResource(R.string.settings_language_system),
                        selected = uiState.language == AppLanguage.SYSTEM,
                        testTag = "lang_option_system",
                        onClick = { viewModel.selectLanguage(context, AppLanguage.SYSTEM, onLocaleChanged) }
                    )
                    LanguageRadioRow(
                        label = stringResource(R.string.settings_language_english),
                        selected = uiState.language == AppLanguage.ENGLISH,
                        testTag = "lang_option_en",
                        onClick = { viewModel.selectLanguage(context, AppLanguage.ENGLISH, onLocaleChanged) }
                    )
                    LanguageRadioRow(
                        label = stringResource(R.string.settings_language_arabic),
                        selected = uiState.language == AppLanguage.ARABIC,
                        testTag = "lang_option_ar",
                        onClick = { viewModel.selectLanguage(context, AppLanguage.ARABIC, onLocaleChanged) }
                    )
                }

                // 3. Reader & Audio Defaults (Synced to Firestore)
                SettingsSectionCard(title = stringResource(R.string.settings_section_reader_defaults)) {
                    Text(
                        text = stringResource(R.string.settings_reader_defaults_caption),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    val prefs = uiState.preferences
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.settings_pref_auto_turn),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Switch(
                            checked = prefs.autoTurn,
                            onCheckedChange = { checked ->
                                viewModel.updateReaderPreferences(prefs.copy(autoTurn = checked))
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = RoyalGold),
                            modifier = Modifier.testTag("pref_auto_turn_switch")
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.settings_pref_sfx_enabled),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Switch(
                            checked = prefs.sfxEnabled,
                            onCheckedChange = { checked ->
                                viewModel.updateReaderPreferences(prefs.copy(sfxEnabled = checked))
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = RoyalGold),
                            modifier = Modifier.testTag("pref_sfx_enabled_switch")
                        )
                    }

                    var sliderVol by remember(prefs.narrationVolume) {
                        mutableStateOf(prefs.narrationVolume.toFloat())
                    }
                    Text(
                        text = stringResource(R.string.settings_pref_narration_volume, (sliderVol * 100f).roundToInt()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Slider(
                        value = sliderVol,
                        onValueChange = { sliderVol = it },
                        onValueChangeFinished = {
                            viewModel.updateReaderPreferences(prefs.copy(narrationVolume = sliderVol.toDouble()))
                        },
                        valueRange = 0f..1f,
                        colors = SliderDefaults.colors(thumbColor = RoyalGold, activeTrackColor = RoyalGold)
                    )

                    var sliderScale by remember(prefs.textScale) {
                        mutableStateOf(prefs.textScale.toFloat())
                    }
                    Text(
                        text = stringResource(R.string.settings_pref_text_scale, sliderScale),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Slider(
                        value = sliderScale,
                        onValueChange = { sliderScale = it },
                        onValueChangeFinished = {
                            viewModel.updateReaderPreferences(prefs.copy(textScale = sliderScale.toDouble()))
                        },
                        valueRange = 0.8f..2.0f,
                        colors = SliderDefaults.colors(thumbColor = RoyalGold, activeTrackColor = RoyalGold)
                    )
                }

                // 4. Temporary Session Storage
                SettingsSectionCard(title = stringResource(R.string.settings_section_session_storage)) {
                    Text(
                        text = stringResource(R.string.settings_storage_notice),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = stringResource(
                            R.string.settings_storage_active,
                            Formatter.formatShortFileSize(context, uiState.cacheStats.activeBytes)
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("settings_active_cache_size")
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(
                            R.string.settings_storage_inactive,
                            Formatter.formatShortFileSize(context, uiState.cacheStats.inactiveBytes),
                            uiState.cacheStats.inactiveSessionCount
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("settings_inactive_cache_size")
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = viewModel::clearInactiveCache,
                        enabled = uiState.cacheStats.inactiveBytes > 0L || uiState.cacheStats.inactiveSessionCount > 0,
                        border = BorderStroke(1.dp, SubtleBorder),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("clear_inactive_cache_button")
                    ) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = null, tint = RoyalGold)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.settings_clear_inactive_cache),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                // 5. Application Info
                SettingsSectionCard(title = stringResource(R.string.settings_section_about)) {
                    Text(
                        text = "${stringResource(R.string.app_name)} — ${stringResource(R.string.settings_app_version, BuildConfig.VERSION_NAME)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    InfoActionRow(
                        label = stringResource(R.string.settings_privacy_policy),
                        testTag = "settings_privacy_button",
                        onClick = { infoDialog = InfoDialogType.PRIVACY }
                    )
                    InfoActionRow(
                        label = stringResource(R.string.settings_terms_of_use),
                        testTag = "settings_terms_button",
                        onClick = { infoDialog = InfoDialogType.TERMS }
                    )
                    InfoActionRow(
                        label = stringResource(R.string.settings_about_app),
                        testTag = "settings_about_button",
                        onClick = { infoDialog = InfoDialogType.ABOUT }
                    )
                }
            }
        }
    }

    if (showSignOutConfirm) {
        AlertDialog(
            onDismissRequest = { showSignOutConfirm = false },
            containerColor = CardSurface,
            title = { Text(stringResource(R.string.settings_sign_out_confirm_title)) },
            text = { Text(stringResource(R.string.settings_sign_out_confirm_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        showSignOutConfirm = false
                        viewModel.signOutConfirmed(context)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("confirm_sign_out_button")
                ) {
                    Text(stringResource(R.string.settings_sign_out_confirm_action))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showSignOutConfirm = false },
                    modifier = Modifier.testTag("cancel_sign_out_button")
                ) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    if (infoDialog != InfoDialogType.NONE) {
        val (titleRes, bodyRes) = when (infoDialog) {
            InfoDialogType.PRIVACY -> R.string.settings_privacy_policy to R.string.privacy_policy_body
            InfoDialogType.TERMS -> R.string.settings_terms_of_use to R.string.terms_of_use_body
            InfoDialogType.ABOUT -> R.string.settings_about_app to R.string.about_app_body
            InfoDialogType.NONE -> 0 to 0
        }
        AlertDialog(
            onDismissRequest = { infoDialog = InfoDialogType.NONE },
            containerColor = CardSurface,
            title = { Text(stringResource(titleRes)) },
            text = { Text(stringResource(bodyRes)) },
            confirmButton = {
                TextButton(onClick = { infoDialog = InfoDialogType.NONE }) {
                    Text(stringResource(R.string.close), color = RoyalGold)
                }
            }
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        border = BorderStroke(1.dp, SubtleBorder),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = RoyalGold
            )
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun LanguageRadioRow(
    label: String,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(
            selected = selected,
            onClick = onClick,
            colors = RadioButtonDefaults.colors(selectedColor = RoyalGold)
        )
        Icon(
            imageVector = Icons.Default.Language,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun InfoActionRow(
    label: String,
    testTag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Default.Info,
            contentDescription = null,
            tint = RoyalGold,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
