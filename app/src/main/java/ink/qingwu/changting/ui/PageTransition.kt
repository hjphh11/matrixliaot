package ink.qingwu.changting.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Keep both pages at the viewport size while Compose animates the navigation change. */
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
            val direction = depth(targetState).compareTo(depth(initialState))
            val enter = slideInHorizontally(tween(230)) { direction * it / 5 } + fadeIn(tween(190))
            val exit = slideOutHorizontally(tween(180)) { -direction * it / 9 } + fadeOut(tween(145))
            (enter togetherWith exit).using(null)
        },
        label = "page"
    ) { page -> content(page) }
}
