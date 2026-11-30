package nibel.runtime

import android.os.Parcelable
import android.util.Log
import androidx.activity.OnBackPressedDispatcher
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import nibel.annotations.DestinationWithResult
import nibel.annotations.ExternalDestination

/**
 * Default implementation of [NavigationController]. Depending on circumstances, relies on 2 tools
 * for navigation:
 * - Fragment transaction manager.
 * - Compose navigation library.
 */
open class NibelNavigationController(
    val internalNavController: NavController,
    val fragmentManager: FragmentManager,
    val onBackPressedDispatcher: OnBackPressedDispatcher,
    val exploredEntries: ExploredEntriesRegistry,
    fragmentSpec: FragmentSpec<*> = Nibel.fragmentSpec,
    composeSpec: ComposeSpec<*> = Nibel.composeSpec,
) : NavigationController(fragmentSpec, composeSpec) {

    protected val fragmentTransactionContext =
        FragmentTransactionContext(fragmentManager)

    protected val composeNavigationContext =
        ComposeNavigationContext(internalNavController, exploredEntries)

    override fun navigateBack() {
        onBackPressedDispatcher.onBackPressed()
    }

    override fun navigateTo(
        externalDestination: ExternalDestination,
        fragmentSpec: FragmentSpec<*>,
        composeSpec: ComposeSpec<*>,
    ) {
        val destinationEntry = Nibel.findEntryFactory(externalDestination)
            ?.newInstance(externalDestination)
            ?: error("Unable to find destination '${externalDestination.javaClass}'")
        navigateTo(entry = destinationEntry, fragmentSpec, composeSpec)
    }

    override fun navigateTo(
        entry: Entry,
        fragmentSpec: FragmentSpec<*>,
        composeSpec: ComposeSpec<*>,
    ) {
        when (entry) {
            is ComposableEntry<*> -> navigateTo(entry, composeSpec)
            is FragmentEntry -> navigateTo(entry, fragmentSpec)
        }
    }

    open fun navigateTo(entry: FragmentEntry, fragmentSpec: FragmentSpec<*>) {
        when (fragmentSpec) {
            is FragmentTransactionSpec -> with(fragmentSpec) {
                fragmentTransactionContext.navigateTo(entry)
            }

            else -> error("Unknown fragment navigation spec '${fragmentSpec.javaClass}'")
        }
    }

    open fun navigateTo(entry: ComposableEntry<*>, composeSpec: ComposeSpec<*>) {
        when (composeSpec) {
            is ComposeNavigationSpec -> with(composeSpec) {
                composeNavigationContext.navigateTo(entry)
            }

            else -> error("Unknown compose navigation spec '${composeSpec.javaClass}'")
        }
    }

    override fun <D, R : Parcelable> navigateForResult(
        destination: D,
        launcher: ResultLauncher<R>,
        fragmentSpec: FragmentSpec<*>,
        composeSpec: ComposeSpec<*>,
    ) where D : ExternalDestination, D : DestinationWithResult<R> {
        val destinationEntry = Nibel.findEntryFactory(destination)
            ?.newInstance(destination)
            ?: error("Unable to find destination '${destination.javaClass}'")
        navigateForResult(ResultEntry(destinationEntry), launcher, fragmentSpec, composeSpec)
    }

    override fun <R : Parcelable> navigateForResult(
        entry: ResultEntry<R>,
        launcher: ResultLauncher<R>,
        fragmentSpec: FragmentSpec<*>,
        composeSpec: ComposeSpec<*>,
    ) {
        when (val target = entry.entry) {
            is FragmentEntry -> {
                launcher.attachTo(target)
                navigateTo(target, fragmentSpec)
                // Only once navigation didn't throw, so a failed call leaves no pending request.
                // A fragment transaction covers the caller only if it replaces it, which the caller
                // detects itself. Any other spec, for example one that starts an activity, is
                // assumed to cover it.
                launcher.request.launch(callerCovered = fragmentSpec !is FragmentTransactionSpec)
            }

            is ComposableEntry<*> -> {
                navigateTo(target, composeSpec)
                // The target belongs to the opened screen, not to this controller, so that
                // chained requests don't overwrite each other.
                val openedEntry = internalNavController.currentBackStackEntry
                check(openedEntry != null && openedEntry.isFor(target)) {
                    "${composeSpec.javaClass.name} didn't show '${target.name}' right away, so it can't " +
                        "be used with navigateForResult()."
                }
                launcher.target.writeTo(openedEntry.savedStateHandle)
                // navigate() already paused the caller, before the request started.
                launcher.request.launch(callerCovered = true)
            }
        }
    }

    override fun setResultAndNavigateBack(result: Parcelable) {
        if (sendResult(result)) navigateBack()
    }

    override fun cancelResultAndNavigateBack() {
        if (sendResult(null)) navigateBack()
    }

    /**
     * Sends [result] to the caller of this controller's screen, and returns whether the screen
     * should navigate back. A screen returns only while it's still shown: later calls, for example
     * from a double tap or during the exit animation, are ignored, so they can't reach the caller
     * of the screen below.
     */
    private fun sendResult(result: Parcelable?): Boolean {
        val screen = screenEntry.takeUnless { sharedByScreens }
        if (screen != null && !screen.isShown()) {
            Log.w(TAG, "Ignored a result from '${screen.destination.route}', which is no longer shown.")
            return false
        }
        val entry = screen ?: internalNavController.currentBackStackEntry
        ResultTarget.from(entry?.savedStateHandle)?.let { fragmentManager.sendResult(it, result) }
        return true
    }

    /**
     * Whether this entry is still on top of a `NavHost` that is still shown. A popped compose
     * screen is no longer on top, and the `NavHost` of a popped fragment stops with it, even while
     * the fragment animates out. The entry doesn't need to be resumed: a screen can return while it
     * animates in, or from an activity result.
     */
    private fun NavBackStackEntry.isShown(): Boolean =
        internalNavController.currentBackStackEntry?.id == id &&
            lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    /** The back stack entry of the screen this controller was created for, if any. */
    private var screenEntry: NavBackStackEntry? = null

    /** Whether a delegate handed this controller to more than one screen. */
    private var sharedByScreens = false

    /**
     * Binds this controller to the screen of [entry]. A controller that a delegate hands to several
     * screens isn't bound to any, and returns from the entry on top, as before. An entry that
     * replaces the bound one with the same id, for example with `launchSingleTop`, is the same
     * screen.
     */
    internal fun bindTo(entry: NavBackStackEntry) {
        if (screenEntry != null && screenEntry?.id != entry.id) sharedByScreens = true
        screenEntry = entry
    }

    private fun NavBackStackEntry.isFor(entry: ComposableEntry<*>): Boolean {
        val route = destination.route ?: return false
        return route == entry.name || route.startsWith("${entry.name}/")
    }
}

private const val TAG = "Nibel"
