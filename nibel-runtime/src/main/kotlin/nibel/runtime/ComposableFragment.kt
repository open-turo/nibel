package nibel.runtime

import android.os.Bundle
import android.os.Parcelable
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import nibel.annotations.ImplementationType
import nibel.annotations.UiEntry
import nibel.annotations.UiExternalEntry

/**
 * Base class for generated screen entries when [ImplementationType.Fragment] is used.
 *
 * See [UiEntry] and [UiExternalEntry].
 */
abstract class ComposableFragment : Fragment() {

    /**
     * [Composable] content of the screen.
     */
    @Composable
    abstract fun ComposableContent()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ) = ComposeView(requireContext()).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        @Suppress("DEPRECATION")
        val args = arguments?.get(Nibel.argsKey) as? Parcelable?

        setContent {
            ProvideNavigationEventDispatcherOwner {
                Nibel.RootDelegate.Content {
                    CompositionLocalProvider(
                        LocalImplementationType provides ImplementationType.Fragment,
                        LocalRootResultTarget provides ResultTarget.from(arguments),
                        LocalHostFragment provides this@ComposableFragment,
                    ) {
                        Nibel.NavigationDelegate.Content(rootArgs = args) {
                            ComposableContent()
                        }
                    }
                }
            }
        }
    }

    /**
     * Navigation Compose looks up a [NavigationEventDispatcherOwner] in the view tree. The activity
     * registers itself there only when its own `setContentView` runs, so a fragment added straight
     * to `android.R.id.content` would find none. Fall back to the activity in that case.
     */
    @Composable
    private fun ProvideNavigationEventDispatcherOwner(content: @Composable () -> Unit) {
        val owner = LocalNavigationEventDispatcherOwner.current
            ?: requireActivity() as? NavigationEventDispatcherOwner
        if (owner == null) {
            content()
        } else {
            CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides owner, content = content)
        }
    }
}
