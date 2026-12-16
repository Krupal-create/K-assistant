package com.kariappa.k

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Full-screen "K is listening" view. Voice only — no typing. */
@Composable
fun ListeningScreen(a: AssistantActivity) {
    val phase = a.phase
    val mode = when (phase) {
        AssistantActivity.Phase.LISTENING, AssistantActivity.Phase.CONFIRM -> OrbMode.LISTENING
        AssistantActivity.Phase.THINKING -> OrbMode.THINKING
        AssistantActivity.Phase.SPEAKING -> OrbMode.SPEAKING
        AssistantActivity.Phase.DONE -> OrbMode.IDLE
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Black.copy(alpha = 0.96f))
            .safeDrawingPadding()
    ) {
        // Top bar: logo + close
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(painterResource(R.drawable.k_logo), contentDescription = "K", modifier = Modifier.size(30.dp))
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { a.finish() }) {
                Icon(Icons.Filled.Close, contentDescription = "Close", tint = Muted)
            }
        }

        Column(
            Modifier.fillMaxSize().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            JarvisOrb(
                mode = mode,
                level = a.level,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clickable(remember { MutableInteractionSource() }, indication = null) { a.talkAgain() },
            )

            Text(
                when (phase) {
                    AssistantActivity.Phase.LISTENING -> "Listening…"
                    AssistantActivity.Phase.CONFIRM -> "Say yes or no"
                    AssistantActivity.Phase.THINKING -> "Thinking…"
                    AssistantActivity.Phase.SPEAKING -> ""
                    AssistantActivity.Phase.DONE -> "Tap the sphere to talk"
                },
                color = Orange,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 1.sp,
            )

            if (a.heard.isNotBlank()) {
                Text(
                    a.heard,
                    color = White.copy(alpha = 0.6f),
                    fontSize = 17.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 14.dp),
                )
            }

            if (a.reply.isNotBlank()) {
                Text(
                    a.reply,
                    color = White,
                    fontSize = 22.sp,
                    lineHeight = 29.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 14.dp),
                )
            }

            AnimatedVisibility(a.confirmQuestion != null, enter = fadeIn(), exit = fadeOut()) {
                Row(Modifier.padding(top = 22.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Button(
                        onClick = { a.confirmYes() },
                        colors = ButtonDefaults.buttonColors(containerColor = Orange, contentColor = White),
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.width(120.dp).height(48.dp),
                    ) { Text("Yes", fontWeight = FontWeight.Bold) }
                    OutlinedButton(
                        onClick = { a.confirmNo() },
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.width(120.dp).height(48.dp),
                    ) { Text("No", color = White) }
                }
            }
            Spacer(Modifier.height(60.dp))
        }
    }
}
