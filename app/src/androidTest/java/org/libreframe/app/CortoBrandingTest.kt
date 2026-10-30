package org.libreframe.app

import android.app.Notification
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.content.res.use
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class CortoBrandingTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private var originalJournal: ByteArray? = null
    private lateinit var scenario: ActivityScenario<MainActivity>
    private var fixture: EditProject? = null

    @Before
    fun setUp() {
        originalJournal = AtomicTextFile(File(context.filesDir, "editor-session.json")).readBytes()
        EditorJournal(context).save(EditorSession())
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun tearDown() {
        scenario.close()
        fixture?.let { ProjectStore(context).delete(it.id) }
        val file = File(context.filesDir, "editor-session.json")
        originalJournal?.let { AtomicTextFile(file).writeBytes(it) } ?: file.delete()
    }

    @Test
    fun launcherSplashLogoAndPrimaryButtonUseCortoIdentity() {
        val info = context.applicationInfo
        assertEquals("Corto", context.packageManager.getApplicationLabel(info).toString())
        assertEquals("org.libreframe.app", context.packageName)
        assertTrue("Android must select a supplied launcher icon.",
            info.icon == R.mipmap.ic_launcher || info.icon == R.mipmap.ic_launcher_round)
        assertEquals(R.style.Theme_Corto_Starting, info.theme)
        val starting = ContextThemeWrapper(context, R.style.Theme_Corto_Starting)
        starting.obtainStyledAttributes(intArrayOf(
            androidx.core.splashscreen.R.attr.postSplashScreenTheme,
            androidx.core.splashscreen.R.attr.windowSplashScreenAnimatedIcon,
        )).use {
            assertEquals(R.style.Theme_Corto, it.getResourceId(0, 0))
            assertEquals(R.drawable.splash_icon, it.getResourceId(1, 0))
        }
        scenario.onActivity {
            val logo = it.findViewById<ImageView>(R.id.brand_logo)
            assertEquals("Corto", logo.contentDescription.toString())
            assertTrue(logo.isAccessibilityHeading)
            assertTrue(logo.width >= 96 * it.resources.displayMetrics.density)
            val create = it.findViewById<MaterialButton>(R.id.create_project)
            assertEquals(it.getColor(R.color.corto_coral), create.backgroundTintList!!.getColorForState(create.drawableState, 0))
            assertEquals(it.getColor(R.color.corto_ink), create.currentTextColor)
            assertEquals(700, create.typeface.weight)
            assertTrue(create.minHeight >= 48 * it.resources.displayMetrics.density)
        }
        val notification = ExportService.notification(context)
        assertEquals(R.drawable.ic_stat_corto, notification.smallIcon.resId)
        assertEquals(context.getColor(R.color.corto_coral), notification.color)
        assertEquals(context.getString(R.string.corto_export_notification), notification.extras.getString(Notification.EXTRA_TITLE))
    }

    @Test
    fun lightAndDarkColorsHaveReadableContrastAndExactSuppliedFontRoles() {
        for (night in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
            val config = Configuration(context.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
            }
            val themed = ContextThemeWrapper(context.createConfigurationContext(config), R.style.Theme_Corto)
            val background = themed.getColor(R.color.corto_background)
            for (foreground in listOf(R.color.corto_on_background, R.color.corto_on_surface_variant, R.color.corto_link)) {
                assertTrue("Insufficient text contrast in mode $night.",
                    ColorUtils.calculateContrast(themed.getColor(foreground), background) >= 4.5)
            }
            assertTrue(ColorUtils.calculateContrast(themed.getColor(R.color.corto_ink), themed.getColor(R.color.corto_coral)) >= 4.5)
            assertTrue(ColorUtils.calculateContrast(themed.getColor(R.color.corto_ink), themed.getColor(R.color.corto_sun)) >= 4.5)
            themed.obtainStyledAttributes(R.style.TextAppearance_Corto_HeadlineMedium, intArrayOf(android.R.attr.fontFamily)).use {
                assertEquals(R.font.nunito_extrabold, it.getResourceId(0, 0))
            }
            themed.obtainStyledAttributes(R.style.TextAppearance_Corto_BodyLarge, intArrayOf(android.R.attr.fontFamily)).use {
                assertEquals(R.font.nunito_sans_regular, it.getResourceId(0, 0))
            }
            themed.obtainStyledAttributes(R.style.TextAppearance_Corto_LabelLarge, intArrayOf(android.R.attr.fontFamily)).use {
                assertEquals(R.font.nunito_sans_bold, it.getResourceId(0, 0))
            }
            val logo = android.util.TypedValue()
            themed.resources.getValue(R.drawable.corto_brand_logo, logo, true)
            assertTrue(logo.string.toString().contains(if (night == Configuration.UI_MODE_NIGHT_YES) "corto_logo_reverse" else "corto_logo.xml"))
        }
    }

    @Test
    fun aboutSurvivesRecreationAndShowsBothCompleteOfflineFontNotices() {
        scenario.onActivity { it.findViewById<Button>(R.id.about_corto).performClick() }
        scenario.recreate()
        for ((label, asset) in listOf(
            "Nunito font license" to "licenses/OFL-Nunito.txt",
            "Nunito Sans font license" to "licenses/OFL-NunitoSans.txt",
            "Open-source dependency notices" to "licenses/dependencies.txt",
        )) {
            val expected = context.assets.open(asset).bufferedReader().use { it.readText() }
            assertTrue(expected.contains(if (asset.endsWith("dependencies.txt")) "Apache License" else "SIL OPEN FONT LICENSE Version 1.1"))
            if (asset.endsWith("dependencies.txt")) {
                for (module in listOf("com.google.android.material:material:1.12.0", "androidx.core:core-splashscreen:1.0.1",
                    "org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")) {
                    assertTrue("Missing runtime notice: $module", expected.contains(module))
                }
            }
            scenario.onActivity {
                requireNotNull(findButton(it.window.decorView, label)).performClick()
                val body = WindowInspector.getGlobalWindowViews().firstNotNullOf {
                    root -> root.findViewById<TextView>(R.id.font_license_text)
                }
                assertEquals(expected, body.text.toString())
            }
            scenario.recreate()
        }
        assertNull(EditorJournal(context).load().projectId)
    }

    @Test
    fun editorUsesOutlinedMaterialFieldsWithoutChangingSavedDraftOrIds() {
        val project = EditProject.create("Corto draft", "content://missing/corto-test", "source.mp4", 2_000_123)
        fixture = project
        ProjectStore(context).save(project)
        scenario.onActivity {
            val owner = ViewModelProvider(it)[EditorViewModel::class.java]
            owner.updateSession(EditorSession(projectId = project.id))
        }
        scenario.recreate()
        scenario.onActivity {
            val input = it.findViewById<TextInputEditText>(R.id.trim_start)
            assertEquals(it.getColor(R.color.corto_on_surface), input.currentTextColor)
            assertEquals(400, input.typeface.weight)
            assertEquals("Trim start in milliseconds", input.contentDescription)
            var ancestor = input.parent
            while (ancestor !is TextInputLayout && ancestor != null) ancestor = ancestor.parent
            assertTrue(ancestor is TextInputLayout)
            assertEquals(TextInputLayout.BOX_BACKGROUND_OUTLINE, (ancestor as TextInputLayout).boxBackgroundMode)
            input.setText("100")
            assertEquals(100_000L, ProjectStore(it).get(project.id)!!.trimStartUs)
            assertEquals(2_000_123L, ProjectStore(it).get(project.id)!!.trimEndUs)
        }
        scenario.recreate()
        scenario.onActivity { assertEquals("100", it.findViewById<TextInputEditText>(R.id.trim_start).text.toString()) }
    }

    private fun findButton(view: View, label: String): Button? {
        if (view is Button && view.text.toString() == label) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) findButton(view.getChildAt(index), label)?.let { return it }
        }
        return null
    }
}
