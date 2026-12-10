package org.libreframe.app.studio.domain.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libreframe.app.studio.domain.SEC
import org.libreframe.app.studio.domain.aclip
import org.libreframe.app.studio.domain.audio
import org.libreframe.app.studio.domain.edit.AddClip
import org.libreframe.app.studio.domain.edit.AddTrack
import org.libreframe.app.studio.domain.edit.EditOutcome
import org.libreframe.app.studio.domain.edit.SetClipEffects
import org.libreframe.app.studio.domain.edit.SetTextContent
import org.libreframe.app.studio.domain.edit.SplitClip
import org.libreframe.app.studio.domain.edit.TimelineEditor
import org.libreframe.app.studio.domain.gclip
import org.libreframe.app.studio.domain.graphics
import org.libreframe.app.studio.domain.media
import org.libreframe.app.studio.domain.overlay
import org.libreframe.app.studio.domain.picture
import org.libreframe.app.studio.domain.project
import org.libreframe.app.studio.domain.sticker
import org.libreframe.app.studio.domain.tclip
import org.libreframe.app.studio.domain.titles
import org.libreframe.app.studio.domain.vclip

class ProjectJsonTest {
    // The configuration the draft store uses: defaults are written so a later app can change them, unknown keys are tolerated.
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    private fun encode(project: Project): String = json.encodeToString(Project.serializer(), project)

    private fun decode(text: String): Project = json.decodeFromString(Project.serializer(), text)

    private fun richProject(): Project {
        val beach = media(uri = "content://media/1", durationUs = 60 * SEC, rotationDegrees = 90, name = "Beach.mp4")
        val styled = vclip("v1", 0, 10 * SEC, srcInUs = 2 * SEC, speed = 2f, media = beach).copy(
            volume = 0.5f,
            muted = true,
            fadeInUs = 1 * SEC,
            fadeOutUs = 2 * SEC,
            transform = Transform(
                x = 0.1f,
                y = -0.2f,
                scale = 1.5f,
                rotationDegrees = 12.5f,
                opacity = 0.8f,
                flipHorizontal = true,
                flipVertical = true,
                crop = CropRect(0.1f, 0.2f, 0.9f, 0.8f),
            ),
            effects = ClipEffects(
                ColorAdjustments(0.2f, -0.1f, 0.3f, 0.05f, -0.05f, 0.1f, -0.1f, 0.4f, 0.3f),
                FilterSelection("vivid", 0.6f),
            ),
        )
        val title = TextContent(
            text = "H\u00e9llo \"w\u00f6rld\"\n\u65e5\u672c\u8a9e \uD83C\uDFAC",
            font = TextFont.SERIF,
            sizeFraction = 0.1f,
            colorArgb = 0xFFFF8800.toInt(),
            bold = true,
            italic = true,
            alignment = TextAlignment.END,
            strokeWidthFraction = 0.01f,
            shadow = true,
            backgroundColorArgb = 0x80000000.toInt(),
            animationIn = TextAnimation.POP,
            animationOut = TextAnimation.FADE,
            animationDurationUs = 500_000L,
        )
        return project(
            listOf(styled, vclip("v2", 10 * SEC, 5 * SEC)),
            overlay("o", 1, vclip("ov", 2 * SEC, 4 * SEC).copy(blendMode = BlendMode.SCREEN), locked = true),
            titles("tt", 1000, tclip("t", 1 * SEC, 3 * SEC, title), hidden = true),
            audio("au", 0, aclip("ac", 0, 8 * SEC), muted = true, solo = true).copy(volume = 0.7f),
        ).copy(
            name = "My trip",
            aspectRatio = AspectRatio.R9_16,
            backgroundColorArgb = 0xFF102030.toInt(),
            createdAtMs = 1_700_000_000_000L,
            updatedAtMs = 1_700_000_100_000L,
        )
    }

    private fun JsonElement.withExtraKeys(): JsonElement = when (this) {
        is JsonObject -> JsonObject(mapValues { it.value.withExtraKeys() } + ("futureField" to JsonPrimitive("ignored")))
        is JsonArray -> JsonArray(map { it.withExtraKeys() })
        else -> this
    }

    @Test
    fun aRichProjectSurvivesAnEncodeDecodeRoundTripUnchanged() {
        val original = richProject()
        assertEquals(original, decode(encode(original)))
    }

    @Test
    fun anEditedProjectRoundTripsToo() {
        val editor = TimelineEditor(project(listOf(vclip("a", 0, 10 * SEC))))
        val steps = listOf(
            AddTrack("t", TrackType.TEXT),
            AddClip("t", tclip("x", 0, 3 * SEC)),
            SetTextContent("x", TextContent(text = "Hi there", bold = true)),
            SetClipEffects("a", ClipEffects(ColorAdjustments(brightness = 0.3f), FilterSelection("noir", 0.5f))),
            SplitClip("a", 4 * SEC, "a2"),
        )
        for (step in steps) assertTrue(step.label, editor.execute(step) is EditOutcome.Applied)

        assertEquals(editor.project, decode(encode(editor.project)))
    }

    @Test
    fun defaultsAreWrittenSoALaterAppVersionCanChangeThem() {
        val text = encode(project(listOf(vclip("a", 0, 10 * SEC))))
        for (expected in listOf("\"schemaVersion\":${Project.SCHEMA_VERSION}", "\"aspectRatio\":\"R16_9\"", "\"blendMode\":\"NORMAL\"", "\"muted\":false", "\"speed\":1.0")) {
            assertTrue("missing $expected in $text", text.contains(expected))
        }
    }

    @Test
    fun stickerAndPictureClipsRoundTripWithTheirTrackTypeStoredByName() {
        val animated = sticker("party").copy(animationIn = TextAnimation.POP, animationOut = TextAnimation.SLIDE, animationDurationUs = 250_000L)
        val original = project(
            listOf(vclip("a", 0, 10 * SEC)),
            graphics(
                "g",
                500,
                gclip("s", 0, 3 * SEC, animated).copy(transform = Transform(x = 0.2f, scale = 0.35f, rotationDegrees = 30f, opacity = 0.5f)),
                gclip("p", 4 * SEC, 2 * SEC, picture(width = 3000, height = 4000)),
            ),
        )
        val text = encode(original)
        for (expected in listOf("\"type\":\"GRAPHIC\"", "\"kind\":\"STICKER\"", "\"kind\":\"PICTURE\"", "\"stickerId\":\"party\"")) {
            assertTrue("missing $expected", text.contains(expected))
        }
        assertEquals(original, decode(text))
    }

    @Test
    fun aVersionOneDraftWithoutGraphicsStillLoads() {
        val v1 = """{"id":"p","schemaVersion":1,"tracks":[{"id":"main","type":"VIDEO","zIndex":0,"name":"Main","clips":[
            {"id":"a","media":{"uri":"file:///clip.mp4","durationUs":60000000,"width":1920,"height":1080},
             "startInTimelineUs":0,"sourceInUs":0,"sourceOutUs":10000000,"label":"a"}]},
            {"id":"t","type":"TEXT","zIndex":1000,"name":"Text 1","clips":[{"id":"x","startInTimelineUs":0,"sourceInUs":0,
             "sourceOutUs":3000000,"text":{"text":"Hi"}}]}]}"""

        val loaded = decode(v1)

        assertEquals(1, loaded.schemaVersion)
        assertTrue(loaded.tracks.flatMap { it.clips }.all { it.graphic == null && !it.isGraphic })
        assertEquals(listOf(TrackType.VIDEO, TrackType.TEXT), loaded.tracks.map { it.type })
        assertEquals("Hi", loaded.clip("x")!!.text!!.text)
        assertTrue(loaded.transitions.isEmpty())
    }

    @Test
    fun sourceHandleTransitionsRoundTripWithTheirTypeAndExactMicroseconds() {
        val original = project(
            listOf(vclip("a", 0L, 2 * SEC, srcInUs = SEC), vclip("b", 2 * SEC, 2 * SEC, srcInUs = SEC)),
        )
        for (type in TransitionType.entries) {
            val p = original.copy(transitions = listOf(Transition("seam", "a", "b", type, 400_001L)))
            val encoded = encode(p)
            assertTrue(encoded.contains("\"type\":\"${type.name}\""))
            assertEquals(p, decode(encoded))
        }
    }

    @Test
    fun aVersionTwoDocumentWithoutTransitionsDefaultsToAnEmptyList() {
        val p = richProject().copy(schemaVersion = 2)
        val encoded = json.parseToJsonElement(encode(p)) as JsonObject
        val oldJson = JsonObject(encoded.filterKeys { it != "transitions" })
        assertEquals(p, decode(oldJson.toString()))
    }

    @Test
    fun enumsAreStoredByNameSoReorderingThemInCodeIsSafe() {
        val text = encode(richProject())
        for (expected in listOf("\"aspectRatio\":\"R9_16\"", "\"type\":\"OVERLAY_VIDEO\"", "\"type\":\"TEXT\"", "\"type\":\"AUDIO\"", "\"blendMode\":\"SCREEN\"", "\"font\":\"SERIF\"", "\"alignment\":\"END\"", "\"animationIn\":\"POP\"")) {
            assertTrue("missing $expected", text.contains(expected))
        }
    }

    @Test
    fun unknownKeysAtEveryLevelAreIgnored() {
        val original = richProject()
        val extended = json.parseToJsonElement(encode(original)).withExtraKeys()
        assertTrue(extended.toString().contains("\"futureField\":\"ignored\""))

        assertEquals(original, json.decodeFromJsonElement(Project.serializer(), extended))
    }

    @Test
    fun aMinimalOlderDocumentFillsEveryMissingFieldWithItsDefault() {
        assertEquals(Project(id = "p"), decode("""{"id":"p"}"""))

        val clip = json.decodeFromString(
            Clip.serializer(),
            """{"id":"c","startInTimelineUs":5,"sourceInUs":0,"sourceOutUs":1000000}""",
        )
        assertEquals(Clip("c", null, 5L, 0L, 1_000_000L), clip)
    }

    @Test
    fun aDraftFromANewerAppKeepsItsSchemaVersionSoTheStoreCanRefuseIt() {
        val newer = decode("""{"id":"p","schemaVersion":99,"futureThing":{"a":[1,2,3]}}""")
        assertEquals(99, newer.schemaVersion)
        assertTrue(newer.schemaVersion > Project.SCHEMA_VERSION)
    }

    @Test
    fun microsecondTimesBeyondIntRangeAndNegativeColoursSurvive() {
        val long = Project(id = "p", backgroundColorArgb = 0xFF000000.toInt()).let { empty ->
            val clip = vclip("a", 0, StudioLimits.MAX_PROJECT_DURATION_US, media = media(durationUs = 2 * StudioLimits.MAX_PROJECT_DURATION_US))
            empty.copy(tracks = empty.tracks.map { it.copy(clips = listOf(clip)) })
        }
        val back = decode(encode(long))
        assertEquals(StudioLimits.MAX_PROJECT_DURATION_US, back.totalDurationUs)
        assertEquals(0xFF000000.toInt(), back.backgroundColorArgb)
        assertEquals(long, back)
    }
}
