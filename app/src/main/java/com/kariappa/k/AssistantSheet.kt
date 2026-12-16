package com.kariappa.k

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** K's popup: a card at the bottom of the screen. Voice only, no typing. Tap outside to close. */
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
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(remember { MutableInteractionSource() }, indication = null) { a.finish() }
    ) {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(10.dp)
                .background(Black, RoundedCornerShape(32.dp))
                .border(1.dp, Orange.copy(alpha = 0.35f), RoundedCornerShape(32.dp))
                .clickable(remember { MutableInteractionSource() }, indication = null) { a.talkAgain() }
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.k_logo), contentDescription = "K", modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    when (phase) {
                        AssistantActivity.Phase.LISTENING -> "Listening…"
                        AssistantActivity.Phase.CONFIRM -> "Say yes or no"
                        AssistantActivity.Phase.THINKING -> "Thinking…"
                        AssistantActivity.Phase.SPEAKING -> "K"
                        AssistantActivity.Phase.DONE -> "Tap to talk"
                    },
                    color = Orange, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                )
            }

            JarvisOrb(mode = mode, level = a.level, modifier = Modifier.size(210.dp))

            if (a.heard.isNotBlank()) {
                Text(
                    a.heard,
                    color = White.copy(alpha = 0.6f), fontSize = 16.sp, textAlign = TextAlign.Center,
                )
            }
            if (a.reply.isNotBlank()) {
                Text(
                    a.reply,
                    color = White, fontSize = 20.sp, lineHeight = 27.sp,
                    fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            AnimatedVisibility(a.confirmQuestion != null, enter = fadeIn(), exit = fadeOut()) {
                Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Button(
                        onClick = { a.confirmYes() },
                        colors = ButtonDefaults.buttonColors(containerColor = Orange, contentColor = White),
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.width(120.dp).height(46.dp),
                    ) { Text("Yes", fontWeight = FontWeight.Bold) }
                    OutlinedButton(
                        onClick = { a.confirmNo() },
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.width(120.dp).height(46.dp),
                    ) { Text("No", color = White) }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}
