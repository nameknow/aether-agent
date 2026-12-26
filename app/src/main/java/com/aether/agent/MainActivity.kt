package com.aether.agent

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aether.agent.ui.MainViewModel
import com.aether.agent.ui.SettingsSheet
import com.aether.core.ui.components.AetherComposerBar
import com.aether.core.ui.components.AgentTimelineCard
import com.aether.core.ui.model.ChatMessage
import com.aether.core.ui.model.ChatRole
import com.aether.core.ui.theme.AetherTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AetherTheme {
                AetherChatScreen()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AetherChatScreen(vm: MainViewModel = viewModel()) {
    val state by vm.uiState.collectAsState()
    val accessibilityConnected by vm.isAccessibilityConnected.collectAsState()
    val context = LocalContext.current

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            CenterAlignedTopAppBar(
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                navigationIcon = {
                    IconButton(onClick = vm::newChat) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Yeni Sohbet"
                        )
                    }
                },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Aether",
                            fontFamily = FontFamily.Serif,
                            fontSize = 22.sp,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(
                                    if (accessibilityConnected) Color(0xFF4F8A5B)
                                    else MaterialTheme.colorScheme.outlineVariant
                                )
                        )
                    }
                },
                actions = {
                    IconButton(onClick = vm::openSettings) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "Ayarlar"
                        )
                    }
                }
            )
        },
        bottomBar = {
            AetherComposerBar(
                input = state.input,
                onInputChange = vm::onInputChange,
                onSend = { vm.sendPrompt() },
                onStop = vm::stopExecution,
                isRunning = state.isRunning,
                providerLabel = "${state.llmConfig.provider.name} • ${state.llmConfig.model.substringAfterLast('/')}"
            )
        }
    ) { innerPadding ->
        if (state.messages.isEmpty()) {
            EmptyWelcomeView(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                accessibilityConnected = accessibilityConnected,
                onQuickPrompt = { vm.sendPrompt(it) }
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                items(state.messages, key = { it.id }) { msg ->
                    ChatMessageRow(msg)
                }
            }
        }
    }

    if (state.showSettings) {
        SettingsSheet(
            currentConfig = state.llmConfig,
            existingKey = vm.getKeyFor(state.llmConfig.provider),
            isAccessibilityEnabled = accessibilityConnected,
            onProviderSelected = { provider -> vm.getKeyFor(provider) },
            onSave = vm::saveSettings,
            onOpenAccessibilitySettings = {
                context.startActivity(
                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            },
            onDismiss = vm::closeSettings
        )
    }
}

@Composable
private fun EmptyWelcomeView(
    modifier: Modifier,
    accessibilityConnected: Boolean,
    onQuickPrompt: (String) -> Unit
) {
    Column(
        modifier = modifier.padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.Start
    ) {
        Text(
            text = "Nasıl yardımcı\nolabilirim?",
            fontFamily = FontFamily.Serif,
            fontSize = 34.sp,
            lineHeight = 40.sp,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = if (accessibilityConnected) {
                "Canlı ekran algılama aktif. Sıfır maliyetli BYOK ve 0-token yerel motorlar hazır."
            } else {
                "Sağ üstten Erişilebilirlik Motorunu açtığında ekranını <30ms içinde okuyabilirim."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(24.dp))

        val quickActions = listOf(
            "Ekranı analiz et (Algı Testi)" to "Mevcut ekrandaki öğeleri <30ms'de ayrıştır",
            "En popüler mangayı bul" to "Reklamsız doğrudan web okuyucu + çalışma belleği",
            "Satranç Koçu (0 Token)" to "Stockfish 19 yerel motoruyla en iyi hamleyi göster"
        )

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            quickActions.forEach { (title, subtitle) ->
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onQuickPrompt(title) },
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatMessageRow(message: ChatMessage) {
    if (message.role == ChatRole.USER) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            Surface(
                modifier = Modifier.widthIn(max = 300.dp),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.secondaryContainer
            ) {
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp)
                )
            }
        }
    } else {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (message.steps.isNotEmpty()) {
                AgentTimelineCard(
                    steps = message.steps,
                    totalTokens = message.totalTokens
                )
            }
            Text(
                text = message.content,
                style = MaterialTheme.typography.bodyLarge,
                lineHeight = 24.sp,
                color = MaterialTheme.colorScheme.onBackground
            )
        }
    }
}
