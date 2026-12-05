package nibel.runtime

import android.os.Parcelable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.fragment.app.Fragment
import androidx.navigation.NavBackStackEntry
import nibel.annotations.ImplementationType

/**
 * Provides instance of [NavigationController] to perform navigation.
 */
val LocalNavigationController = compositionLocalOf<NavigationController> {
    error("LocalNavigationController not present")
}

/**
 * Provides information about the [ImplementationType] of a current compose screen. In case
 * composable function is called directly, `null` is returned.
 */
val LocalImplementationType = compositionLocalOf<ImplementationType?> {
    null
}

/**
 * Provides args of the current compose screen or `null` if it has no args.
 */
val LocalArgs = compositionLocalOf<Parcelable?> {
    null
}

/**
 * Creates the [NavigationController] of each screen in a Nibel `NavHost`, with
 * [NavigationDelegate.rememberNavigationController].
 */
internal val LocalScreenNavigationController =
    compositionLocalOf<(@Composable () -> NavigationController)?> { null }

/**
 * Shows the screen of [backStackEntry] with its args, and gives it its own [NavigationController],
 * so that it returns results from its own entry rather than from whichever entry is on top when it
 * calls.
 */
@Composable
internal fun ScreenContent(backStackEntry: NavBackStackEntry, content: @Composable () -> Unit) {
    val args = backStackEntry.arguments?.getNibelArgs<Parcelable>()
    val rememberController = LocalScreenNavigationController.current
    if (rememberController == null) {
        CompositionLocalProvider(LocalArgs provides args, content = content)
    } else {
        val controller = rememberController()
        val hostFragment = LocalHostFragment.current
        if (controller is NibelNavigationController) {
            SideEffect { controller.bindTo(backStackEntry, hostFragment) }
        }
        CompositionLocalProvider(
            LocalNavigationController provides controller,
            LocalArgs provides args,
            content = content,
        )
    }
}

/**
 * Result target of a [ComposableFragment] opened for a result, handed to its root compose screen.
 */
internal val LocalRootResultTarget = compositionLocalOf<ResultTarget?> {
    null
}

/**
 * The [ComposableFragment] that hosts the current Nibel `NavHost`, if any. Its root screen returns
 * through it and closes it.
 */
internal val LocalHostFragment = compositionLocalOf<Fragment?> {
    null
}
