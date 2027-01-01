package ink.qingwu.changting.ui

import androidx.compose.animation.*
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
                (slideInHorizontally(tween(240)) { it } togetherWith ExitTransition.KeepUntilTransitionsFinished)
                    .using(null)
            } else {
                (EnterTransition.None togetherWith slideOutHorizontally(tween(240)) { it })
                    .apply { targetContentZIndex = -1f }.using(null)
            }
        },
        label = "page"
    ) { page -> content(page) }
}
