package nibel.runtime

import android.os.Parcelable
import android.util.Log
import androidx.activity.OnBackPressedDispatcher
import androidx.fragment.app.Fragment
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
        if (sendResult(result)) closeScreen()
    }

    override fun cancelResultAndNavigateBack() {
        if (sendResult(null)) closeScreen()
    }

    /**
     * Sends [result] to the caller of this controller's screen, and returns whether the screen
     * should navigate back. A screen returns only while it's still shown: later calls, for example
     * from a double tap or during the exit animation, are ignored, so they can't reach the caller
     * of the screen below.
     */
    private fun sendResult(result: Parcelable?): Boolean {
        val screen = screenEntry.takeUnless { sharedByScreens }
        if (closing) {
            Log.w(TAG, "Ignored a result from a screen that is already closing.")
            return false
        }
        if (screen != null && !screen.isShown()) {
            Log.w(TAG, "Ignored a result from '${screen.destination.route}', which is no longer shown.")
            return false
        }
        val entry = screen ?: internalNavController.currentBackStackEntry
        ResultTarget.from(entry?.savedStateHandle)?.let { fragmentManager.sendResult(it, result) }
        return true
    }

    /**
     * Closes this controller's screen after it returned.
     *
     * The root screen of a fragment added over a caller that is still started pops the fragment's
     * back stack entry itself. The back dispatcher, which [navigateBack] uses, would reach the
     * started caller first if it handles back itself, and the screen would stay open. Every other
     * screen navigates back with [navigateBack], so its own back handling still runs.
     *
     * Override it to close differently, for example to finish an activity that hosts the screen.
     */
    protected open fun closeScreen() {
        val host = hostFragment?.takeIf {
            !sharedByScreens && screenEntry?.isRoot() == true &&
                it.isOnTopOfItsContainer() && it.coversAStartedFragment()
        }
        if (host != null) {
            // Not popped right away: a return can be forwarded from a result callback that runs
            // while the fragment manager is executing transactions.
            closing = true
            host.parentFragmentManager.popBackStack()
        } else {
            navigateBack()
        }
    }

    /**
     * Whether this fragment is the last one shown in its container and its manager can pop its last
     * back stack entry now. Like the back dispatcher, the pop reverses the last entry, which is the
     * one that showed this fragment when the fragment was opened with a back stack entry.
     */
    private fun Fragment.isOnTopOfItsContainer(): Boolean {
        if (!isAdded) return false
        val manager = parentFragmentManager
        return manager.backStackEntryCount > 0 && !manager.isStateSaved && manager.findFragmentById(id) === this
    }

    /**
     * Whether another fragment of this fragment's manager is still shown and started: a caller this
     * fragment was added over, rather than one it replaced, whose back handling can take back first.
     */
    private fun Fragment.coversAStartedFragment(): Boolean = parentFragmentManager.fragments.any { other ->
        other !== this && !other.isHidden && other.view != null &&
            other.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    }

    private fun NavBackStackEntry.isRoot(): Boolean = destination.id == internalNavController.graph.startDestinationId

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

    /** The fragment that hosts the `NavHost` of this controller's screen, if any. */
    private var hostFragment: Fragment? = null

    /**
     * Whether [closeScreen] popped the host fragment. The pop runs later, and until then the screen
     * is still shown, so this keeps a second return from popping the caller as well.
     */
    private var closing = false

    /**
     * Binds this controller to the screen of [entry]. A controller that a delegate hands to several
     * screens isn't bound to any, and returns from the entry on top, as before. An entry that
     * replaces the bound one with the same id, for example with `launchSingleTop`, is the same
     * screen.
     */
    internal fun bindTo(entry: NavBackStackEntry, hostFragment: Fragment? = null) {
        if (screenEntry != null && screenEntry?.id != entry.id) sharedByScreens = true
        screenEntry = entry
        this.hostFragment = hostFragment
    }

    private fun NavBackStackEntry.isFor(entry: ComposableEntry<*>): Boolean {
        val route = destination.route ?: return false
        return route == entry.name || route.startsWith("${entry.name}/")
    }
}

private const val TAG = "Nibel"
