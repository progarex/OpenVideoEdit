package org.libreframe.app.studio

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import org.libreframe.app.studio.container.StudioContainer
import org.libreframe.app.studio.data.ThumbnailProvider
import org.libreframe.app.studio.presentation.home.HomeEffect
import org.libreframe.app.studio.presentation.home.HomeIntent
import org.libreframe.app.studio.presentation.home.HomeViewModel
import org.libreframe.app.studio.ui.home.HomeScreen
import org.libreframe.app.studio.ui.theme.CortoStudioTheme

private const val LONG_MESSAGE_CHARS = 70
private const val OPEN_DEBOUNCE_MS = 800L

/**
 * The Corto Studio projects home and the app's entry point (the app module declares it as the launcher). Each project
 * opens in its own [StudioActivity].
 */
class StudioHomeActivity : ComponentActivity() {
    private val container by lazy { StudioContainer.get(applicationContext) }

    private val viewModel: HomeViewModel by viewModels {
        HomeViewModel.Factory(container.library) { container.pruneUnreferencedRecordings() }
    }

    private var lastOpenAtMs = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CortoStudioTheme {
                StudioHomeHost(
                    viewModel = viewModel,
                    thumbnails = container.thumbnails,
                    onOpenEditor = ::openEditor,
                )
            }
        }
    }

    private fun openEditor(projectId: String, isNew: Boolean) {
        // A double tap must not stack two editors on the same project.
        val now = SystemClock.elapsedRealtime()
        if (now - lastOpenAtMs < OPEN_DEBOUNCE_MS) return
        lastOpenAtMs = now
        launch(StudioActivity.intent(this, projectId, pickMedia = isNew))
    }

    private fun launch(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    } catch (e: SecurityException) {
        false
    }

}

/** Android side of the home: snackbars, refresh on return and navigation effects. The screen stays stateless. */
@Composable
internal fun StudioHomeHost(
    viewModel: HomeViewModel,
    thumbnails: ThumbnailProvider,
    onOpenEditor: (projectId: String, isNew: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestOpenEditor by rememberUpdatedState(onOpenEditor)
    val context = LocalContext.current
    val onIntent: (HomeIntent) -> Unit = remember(viewModel) { { intent -> viewModel.onIntent(intent) } }

    fun showMessage(text: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(
                message = text,
                duration = if (text.length > LONG_MESSAGE_CHARS) SnackbarDuration.Long else SnackbarDuration.Short,
            )
        }
    }

    LaunchedEffect(viewModel, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.effects.collect { effect ->
                when (effect) {
                    is HomeEffect.OpenEditor -> latestOpenEditor(effect.projectId, effect.isNew)
                    is HomeEffect.Message -> showMessage(effect.text)
                    HomeEffect.RateApp -> if (!RateApp.open(context.packageName, context::startActivity)) {
                        showMessage("Google Play couldn't be opened. Install the Play Store or a browser, then try again.")
                    }
                }
            }
        }
    }

    // Coming back from the editor re-reads the library, so edits, renames and new projects show up.
    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.onIntent(HomeIntent.Refresh) }

    HomeScreen(
        state = state,
        thumbnails = thumbnails,
        snackbarHostState = snackbarHostState,
        onIntent = onIntent,
        modifier = modifier,
    )
}
