package dev.synapsehealth.ui.mascot

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.synapsehealth.R

enum class VaultBoyState(val label: String, val accessibilityLabel: String, internal val drawableId: Int) {
    IDLE("首页待机", "角色首页待机，微笑并叉腰", R.drawable.vault_boy_idle),
    SYNC("抬腕同步", "角色抬起手腕查看手表", R.drawable.vault_boy_sync),
    LOOK_DOWN("低头盯秤", "角色叉腰低头观察体重秤读数", R.drawable.vault_boy_look_down),
    THUMBS_UP("经典点赞", "角色眨眼并竖起大拇指", R.drawable.vault_boy_thumbs_up),
    CONFUSED("困惑状态", "角色歪头露出困惑表情", R.drawable.vault_boy_confused),
}

internal fun shouldShowThumbsUp(state: VaultBoyState): Boolean = state == VaultBoyState.THUMBS_UP

internal fun keepsHandAtHip(state: VaultBoyState): Boolean = !shouldShowThumbsUp(state)

@Composable
fun VaultBoyMascot(
    state: VaultBoyState,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    enableIdleBreathing: Boolean = true,
    enableSyncPulse: Boolean = true,
    enableStateTransition: Boolean = true,
    onWatchClick: (() -> Unit)? = null,
) {
    val currentClick by rememberUpdatedState(onWatchClick)
    val breath by rememberInfiniteTransition(label = "mascotBreathing").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1900), RepeatMode.Reverse), label = "breathing",
    )
    val breathing = if (enableIdleBreathing && state == VaultBoyState.IDLE) breath else 0f
    val imageModifier = Modifier.fillMaxSize().graphicsLayer {
        scaleY = 1f + breathing * .004f
        translationY = -breathing * 1.1.dp.toPx()
    }
    Box(
        modifier = modifier
            .aspectRatio(8f / 7f)
            .clickable(enabled = onWatchClick != null) { currentClick?.invoke() }
            .semantics {
                this.contentDescription = contentDescription ?: state.accessibilityLabel
                if (onWatchClick != null) {
                    role = Role.Button
                    onClick(label = "点手表同步") { currentClick?.invoke(); true }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val image: @Composable (VaultBoyState) -> Unit = { target ->
            Image(
                painter = painterResource(target.drawableId),
                contentDescription = contentDescription ?: target.accessibilityLabel,
                modifier = imageModifier,
            )
        }
        if (enableStateTransition) {
            AnimatedContent(
                targetState = state,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    (fadeIn(tween(190)) + scaleIn(initialScale = .97f, animationSpec = tween(190))) togetherWith
                        (fadeOut(tween(150)) + scaleOut(targetScale = 1.02f, animationSpec = tween(150)))
                },
                label = "mascotStateTransition",
            ) { target -> image(target) }
        } else image(state)
        // The generated PNGs contain their own pose-specific visual details.
        // Compose supplies only the shared breathing and state-transition motion.
    }
}

@Composable
fun VaultBoyPreviewScreen(modifier: Modifier = Modifier) {
    var state by remember { mutableStateOf(VaultBoyState.IDLE) }
    Column(
        modifier.fillMaxWidth().padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        VaultBoyMascot(state, Modifier.widthIn(max = 360.dp).fillMaxWidth())
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VaultBoyState.entries.forEach { item ->
                FilterChip(selected = state == item, onClick = { state = item }, label = { Text(item.label) })
            }
        }
    }
}
