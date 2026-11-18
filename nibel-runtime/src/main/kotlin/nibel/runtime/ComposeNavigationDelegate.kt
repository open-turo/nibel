package nibel.runtime

import android.os.Parcelable
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.currentCompositionLocalContext
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.fragment.app.FragmentActivity
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument

private const val ROOT_ROUTE = "@root"

data class NavigationControllerArgs(
    val internalNavController: NavController,
    val exploredEntries: ExploredEntriesRegistry,
)

open class ComposeNavigationDelegate : NavigationDelegate<NavigationControllerArgs> {

    @Composable
    override fun rememberNavigationController(args: NavigationControllerArgs): NavigationController {
        val activity = LocalContext.current as FragmentActivity
        val onBackPressedDispatcher =
            LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher

        return remember(args.internalNavController) {
            NibelNavigationController(
                fragmentManager = activity.supportFragmentManager,
                onBackPressedDispatcher = onBackPressedDispatcher,
                internalNavController = args.internalNavController,
                exploredEntries = args.exploredEntries,
            )
        }
    }

    @Composable
    override fun Content(rootArgs: Parcelable?, content: @Composable () -> Unit) {
        val internalNavController = rememberNavController()
        val rootResultTarget = LocalRootResultTarget.current
        val exploredEntries = rememberSaveable(
            saver = ExploredEntriesSaver(),
            init = { ExploredEntriesRegistry() },
        )

        val controllerArgs = NavigationControllerArgs(
            internalNavController = internalNavController,
            exploredEntries = exploredEntries,
        )
        // Each screen gets its own controller, created with the composition locals of the NavHost
        // rather than of the screen's entry, as when the NavHost had a single controller.
        val hostLocals = currentCompositionLocalContext
        val rememberScreenController: @Composable () -> NavigationController = remember(controllerArgs, hostLocals) {
            {
                var controller: NavigationController? = null
                CompositionLocalProvider(hostLocals) { controller = rememberNavigationController(controllerArgs) }
                checkNotNull(controller)
            }
        }

        CompositionLocalProvider(LocalScreenNavigationController provides rememberScreenController) {
            NavHost(internalNavController, startDestination = ROOT_ROUTE) {
                registerComposable(
                    name = ROOT_ROUTE,
                    argsType = rootArgs?.javaClass,
                    defaultArgs = rootArgs,
                ) {
                    // Once per back stack entry, not on every recomposition.
                    DisposableEffect(it) {
                        rootResultTarget?.writeTo(it.savedStateHandle)
                        onDispose {}
                    }
                    ScreenContent(it, content)
                }
                for (entry in exploredEntries) {
                    registerComposable(
                        name = entry.name,
                        argsType = entry.args?.javaClass,
                        defaultArgs = null,
                        content = entryDestinationContent(entry),
                    )
                }
            }
        }
    }

    private fun <A : Parcelable> NavGraphBuilder.registerComposable(
        name: String,
        argsType: Class<A>?,
        defaultArgs: A?,
        content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit,
    ) {
        if (argsType == null) {
            composable(route = name, content = content)
        } else {
            val route = if (defaultArgs == null) {
                "$name/{${Nibel.argsKey}}"
            } else {
                "$name?${Nibel.argsKey}={${Nibel.argsKey}}"
            }
            composable(
                route = route,
                arguments = listOf(
                    navArgument(Nibel.argsKey) {
                        type = ParcelableType(argsType)
                        if (defaultArgs != null) {
                            defaultValue = defaultArgs
                        }
                    },
                ),
                content = content,
            )
        }
    }
}
