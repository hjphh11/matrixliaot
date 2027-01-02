package ink.qingwu.changting.ui

import androidx.compose.animation.*
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Keep both pages at the viewport size while Compose animates the navigation change. */
@OptIn(ExperimentalAnimationApi::class)
@Composable
internal fun <T> PageTransition(
    target: T,
    depth: (T) -> Int,
    content: @Composable (T) -> Unit
) {
    AnimatedContent(
        targetState = target,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            // 让下层页面保持不透明，避免两层同时淡出露出窗口底色。
            val forward = depth(targetState) >= depth(initialState)
            if (forward) {
                (slideInHorizontally(tween(260)) { it } togetherWith slideOutHorizontally(tween(260)) { -it / 5 })
                    .using(null)
            } else {
                (slideInHorizontally(tween(220)) { -it / 5 } togetherWith slideOutHorizontally(tween(220)) { it })
                    .apply { targetContentZIndex = -1f }.using(null)
            }
        },
        label = "page"
    ) { page -> content(page) }
}

@Composable
internal fun backGesture(enabled: Boolean = true, back: () -> Unit): Modifier {
    val progress = remember { Animatable(0f) }
    PredictiveBackHandler(enabled) { events ->
        try {
            events.collect { progress.snapTo(it.progress) }
            back()
            progress.snapTo(0f)
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) { progress.animateTo(0f, tween(150)) }
            throw cancelled
        }
    }
    return Modifier.graphicsLayer {
        scaleX = 1f - progress.value * .045f
        scaleY = scaleX
        translationX = progress.value * size.width * .06f
    }
}
