package com.kariappa.k

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** K's panel: stays at the bottom of the screen and keeps listening while you use apps. */
@Composable
fun PanelContent(onClose: () -> Unit) {
    val phase = KState.phase
    val mode = when (phase) {
        KState.Phase.LISTENING, KState.Phase.CONFIRM -> OrbMode.LISTENING
        KState.Phase.THINKING -> OrbMode.THINKING
        KState.Phase.SPEAKING -> OrbMode.SPEAKING
        KState.Phase.IDLE -> OrbMode.IDLE
    }
    Column(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(8.dp)
            .background(Black.copy(alpha = 0.96f), RoundedCornerShape(28.dp))
            .border(1.dp, Orange.copy(alpha = 0.4f), RoundedCornerShape(28.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .animateContentSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.k_logo), contentDescription = "K", modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                when (phase) {
                    KState.Phase.LISTENING -> "Listening…"
                    KState.Phase.CONFIRM -> "Say yes or no"
                    KState.Phase.THINKING -> "Thinking…"
                    KState.Phase.SPEAKING -> "K"
                    KState.Phase.IDLE -> ""
                },
                color = Orange, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Filled.Close, contentDescription = "Close K", tint = Muted)
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            JarvisOrb(
                mode = mode,
                level = KState.level,
                modifier = Modifier
                    .size(96.dp)
                    .clickable(remember { MutableInteractionSource() }, indication = null) { KBus.session?.talkAgain() },
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                if (KState.heard.isNotBlank()) {
                    Text(
                        KState.heard, color = White.copy(alpha = 0.6f), fontSize = 14.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (KState.reply.isNotBlank()) {
                    Box(Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState())) {
                        Text(KState.reply, color = White, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
                    }
                }
                if (KState.note.isNotBlank()) {
                    Text(KState.note, color = Orange.copy(alpha = 0.85f), fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }

        AnimatedVisibility(KState.confirm != null, enter = fadeIn(), exit = fadeOut()) {
            Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = { KBus.session?.confirmYes() },
                    colors = ButtonDefaults.buttonColors(containerColor = Orange, contentColor = White),
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.width(120.dp).height(44.dp),
                ) { Text("Yes", fontWeight = FontWeight.Bold) }
                OutlinedButton(
                    onClick = { KBus.session?.confirmNo() },
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.width(120.dp).height(44.dp),
                ) { Text("No", color = White) }
            }
        }
    }
}

/** Full-screen version, used on the lock screen (where the floating panel can't be drawn). */
@Composable
fun ListeningScreen(onClose: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(remember { MutableInteractionSource() }, indication = null) { onClose() }
    ) {
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            Box(Modifier.clickable(remember { MutableInteractionSource() }, indication = null) { }) {
                PanelContent(onClose = onClose)
            }
        }
    }
}

/** Shown while K starts up, instead of a blank screen. */
@Composable
fun KLoader(message: String = "Waking up, Sir…") {
    Box(Modifier.fillMaxSize().background(Black), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth(0.85f), contentAlignment = Alignment.Center) {
            JarvisOrb(OrbMode.THINKING, 0.2f, Modifier.fillMaxWidth().heightIn(max = 380.dp).padding(8.dp).then(Modifier.height(340.dp)))
            Image(painterResource(R.drawable.k_logo), contentDescription = "K", modifier = Modifier.size(70.dp))
        }
        Text(
            message, color = Muted, fontSize = 15.sp, textAlign = TextAlign.Center,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 90.dp),
        )
    }
}
