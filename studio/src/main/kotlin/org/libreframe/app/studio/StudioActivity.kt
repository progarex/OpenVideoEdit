package org.libreframe.app.studio

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import org.libreframe.app.studio.container.StudioContainer
import org.libreframe.app.studio.presentation.EditorViewModel
import org.libreframe.app.studio.ui.theme.CortoStudioTheme

/** Entry point of Corto Studio; [StudioHost] owns everything that needs the Activity. */
class StudioActivity : ComponentActivity() {
    private val viewModel: EditorViewModel by viewModels {
        EditorViewModel.Factory(StudioContainer.get(applicationContext).dependencies)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CortoStudioTheme {
                StudioHost(viewModel = viewModel, onFinish = ::finish)
            }
        }
    }
}
