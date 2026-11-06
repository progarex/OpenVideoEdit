package org.libreframe.app.studio

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import org.libreframe.app.studio.container.StudioContainer
import org.libreframe.app.studio.presentation.EditorViewModel
import org.libreframe.app.studio.ui.theme.CortoStudioTheme

/**
 * The Corto Studio editor for one library project; [StudioHost] owns everything that needs the Activity. Started from
 * the projects home ([StudioHomeActivity]) with [EXTRA_PROJECT_ID]; without it a new project is started. The id is
 * kept in the saved state, so the same project comes back after process death.
 */
class StudioActivity : ComponentActivity() {
    private lateinit var projectId: String

    private val viewModel: EditorViewModel by viewModels {
        EditorViewModel.Factory(StudioContainer.get(applicationContext).editorDependencies(projectId), projectId)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val library = StudioContainer.get(applicationContext).library
        projectId = savedInstanceState?.getString(STATE_PROJECT_ID)
            ?: intent.getStringExtra(EXTRA_PROJECT_ID)?.takeIf { id -> isValidId(id) }
            ?: library.newProjectId()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val pickMediaOnStart = intent.getBooleanExtra(EXTRA_PICK_MEDIA, false)
        setContent {
            CortoStudioTheme {
                StudioHost(viewModel = viewModel, onFinish = ::finish, pickMediaOnStart = pickMediaOnStart)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_PROJECT_ID, projectId)
    }

    private fun isValidId(id: String): Boolean = try {
        StudioContainer.get(applicationContext).library.store(id)
        true
    } catch (e: IllegalArgumentException) {
        false
    }

    companion object {
        const val EXTRA_PROJECT_ID = "org.libreframe.app.studio.extra.PROJECT_ID"
        const val EXTRA_PICK_MEDIA = "org.libreframe.app.studio.extra.PICK_MEDIA"
        private const val STATE_PROJECT_ID = "org.libreframe.app.studio.state.PROJECT_ID"

        /** Opens library project [projectId]; with [pickMedia] the video picker opens as soon as the editor is ready. */
        fun intent(context: Context, projectId: String, pickMedia: Boolean = false): Intent =
            Intent(context, StudioActivity::class.java)
                .putExtra(EXTRA_PROJECT_ID, projectId)
                .putExtra(EXTRA_PICK_MEDIA, pickMedia)
    }
}
