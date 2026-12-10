package org.libreframe.app.studio.ui.help

internal enum class HelpCategory(val label: String) {
    GUIDES("Guides"),
    QUESTIONS("Common questions"),
}

internal data class HelpArticle(
    val id: String,
    val category: HelpCategory,
    val title: String,
    val paragraphs: List<String>,
)

internal object HelpContent {
    val articles: List<HelpArticle> = listOf(
        HelpArticle(
            id = "guide-first-project",
            category = HelpCategory.GUIDES,
            title = "Start a project and add videos",
            paragraphs = listOf(
                "1. Open Corto and tap New project on the Studio projects home. These instructions describe Studio in version 0.2.1, the only editor in the main app, which requires Android 10 (API 29) or newer.",
                "2. In the video picker, choose up to 20 videos at once and confirm your selection. Use locally available files for an offline edit. A cloud-backed picker provider may need its own connection before Corto can read a file.",
                "3. Wait for importing to finish. Accepted videos are placed in order on the main video track. Read any message about skipped files or footage shortened to fit the project limit, then check the resulting clips.",
                "4. To extend the sequence, open Add Media > Add videos. To insert at a chosen position instead, move the playhead and use Add Media > At playhead. Check the new order and timing before continuing.",
                "5. Tap Play to review, then Pause before editing. The top bar and timeline show how much time remains before the 60:00 project cap. Import may shorten footage or skip items when there is not enough room.",
                "6. Tap the project title to rename it. Leave with the editor's back control to return to the projects home, where a card reopens the saved project. Cancelling the initial picker without making an edit does not save an empty project.",
            ),
        ),
        HelpArticle(
            id = "guide-timeline-cuts",
            category = HelpCategory.GUIDES,
            title = "Trim, split, reorder and undo",
            paragraphs = listOf(
                "1. Tap a clip in the timeline to select it. Tap or drag the ruler to move the playhead; use Zoom in, Zoom out or a two-finger pinch to see a smaller or larger time range. Drag vertically through the lanes to reach other tracks.",
                "2. Drag a selected clip's edge handle to trim it. Edges snap to the playhead, nearby clip edges and the timeline origin. A handle stops at source, neighbour or project limits; it cannot reveal footage beyond the original file.",
                "3. For a cut at the playhead, select the clip and open Trim > Start here to keep the part after that point, or End here to keep the part before it. Reset trim restores the available source range when the resulting edit is allowed.",
                "4. Move the playhead inside the clip and open Split > Split. Each resulting half must be at least 100 ms long. Split all cuts eligible clips on unlocked tracks at that point; it is not just a cut of the selected lane.",
                "5. Long-press a clip body, then drag it. On the main video track this reorders the sequence; on other lanes it moves the clip's placement. Review titles, graphics and audio afterwards rather than assuming they follow a reordered video.",
                "6. Trim > Duplicate creates another clip; Trim > Delete removes the selected clip from the edit, not its source file. Use Undo in the top bar to reverse an edit and Redo to restore it. Selecting a clip or zooming is not an editing command.",
                "7. If an action is dimmed, tap it to read its reason. Select the right clip, move away from its edges, or use Unlock in the track menu. If an existing transition blocks a trim, split or reorder, remove that transition first and recreate it after the edit.",
            ),
        ),
        HelpArticle(
            id = "guide-picture-adjustments",
            category = HelpCategory.GUIDES,
            title = "Frame the picture, adjust color and choose a canvas",
            paragraphs = listOf(
                "1. Select a video clip and open Adjust > Canvas to choose the project's Aspect ratio, such as 16:9, 9:16 or 1:1. Choose a Background swatch for any space the picture leaves uncovered. Canvas is a project setting, not a change to the source file.",
                "2. Use Overlay > Fit to keep the whole picture visible, or Fill to cover the canvas and crop excess at the edges. Check the result after changing aspect ratio; a filled picture can lose important details near its borders.",
                "3. Open Adjust > Crop and change Left cut, Top cut, Right cut or Bottom cut. At least 10% stays visible in each direction. Reset crop clears only the crop. Adjust > Rotate, Flip H and Flip V change orientation; rotation and flipping also work on stickers and pictures.",
                "4. Open Adjust > Color. Light contains Brightness, Contrast, Highlights and Shadows; Color contains Saturation, Temperature and Tint; Detail contains Sharpness and Vignette. Release a slider to commit its change.",
                "5. Hold Compare to temporarily see the original color treatment, or tap it to switch and tap again to return. Color Reset clears manual adjustments, not the look or video style. In Effects > Filters, choose a color look and a Video effect, then set their separate strengths. Choosing a different look/style starts at 100%; 0% makes that effect invisible.",
                "6. Video effects include blur/focus/tilt-shift, glow, pixelation, RGB split/glitch, grain/VHS, sepia/duotone, kaleidoscope and mirror. The 2x2 grid and triptych repeat this selected clip; they do not import different cameras. Focus uses a fixed central region, not automatic person tracking. Effects > Remove clears both the look and style while keeping manual Color adjustments.",
                "6. Adjust > Reset clears the selected video's color adjustments and geometry, not its filter, speed or opacity. Use Undo for a mistaken reset. Studio's video color path is SDR only; HDR and wide-color sources are rejected rather than converted.",
            ),
        ),
        HelpArticle(
            id = "guide-titles",
            category = HelpCategory.GUIDES,
            title = "Write and animate a title",
            paragraphs = listOf(
                "1. Move the playhead to where the title should begin and open Text > Add text. A new title starts as a three-second clip on a text lane. Select that title and use Text > Edit to change it later.",
                "2. Replace the placeholder in the Text field with your own words, up to 200 characters. Style offers Font, Size, Bold, Italic and Alignment; Color offers Text color, Outline width, Outline color and Shadow.",
                "3. In Background, choose a Background color and adjust Background opacity, or choose None. Tap Done when you finish typing. Text editing is manual; the title does not transcribe or translate your video.",
                "4. Drag the selected title in the preview to position it, pinch to scale and twist to rotate. In the timeline, trim its handles to set its visible interval or long-press and drag its body to change when it appears.",
                "5. Open Text > Animation. Choose None, Fade, Slide or Pop under Animate in and Animate out, then set Duration when available. Each entrance or exit lasts at most two seconds and at most half of the title's length.",
                "6. Seek before the title, press Play and check the entrance, readable hold and exit. An animated title can be invisible at its very first or last instant. Use Undo to reverse a style or animation change; there is no automatic caption engine or subtitle-import workflow here.",
            ),
        ),
        HelpArticle(
            id = "guide-stickers-pictures",
            category = HelpCategory.GUIDES,
            title = "Place and animate stickers or pictures",
            paragraphs = listOf(
                "1. Set the playhead where the graphic should start. Open Stickers > Corto and tap a built-in sticker. The grid stays open so you can add another; each tap adds a separate clip.",
                "2. For your own artwork, use Stickers > Import to choose an image file, such as PNG or WebP. Use Stickers > Picture for a photo from the gallery picker. Choose files you have permission to use; neither action generates an image.",
                "3. A new graphic lasts three seconds on a sticker lane. Select it, drag in the preview to position it, pinch to scale and twist to rotate. Adjust > Rotate, Flip H and Flip V also work on the selection.",
                "4. Drag its timeline handles to change its duration, or long-press and drag the body to change its start time. Stickers > Opacity controls transparency. Graphics draw above video layers and below text; a picture is an overlay, not a main-track slideshow clip.",
                "5. Open Stickers > Animation and choose Animate in and Animate out: None, Fade, Slide or Pop. Set Duration when enabled, up to two seconds or half the graphic's length for each animation, then play through the interval.",
                "6. If an image is refused, read the import reason and use a smaller, readable copy, keeping the original. Import rejects files over 40 MB, a side over 16,384 pixels or more than 120 megapixels. Video Color, Filters and Blend tools do not apply to graphics.",
            ),
        ),
        HelpArticle(
            id = "guide-video-overlays",
            category = HelpCategory.GUIDES,
            title = "Add an overlay and understand its preview",
            paragraphs = listOf(
                "1. Move the playhead to the overlay's start and open Overlay > Add overlay to pick a video. It goes onto an overlay video lane above the main track. Up to six overlay tracks are supported by the project model, not a promise of smooth playback on every phone.",
                "2. Select the overlay clip and use the preview handles or drag, pinch and twist gestures to position, scale and rotate it. Overlay > Fit and Fill control framing; Opacity lets lower layers show through.",
                "3. Use the timeline handles to trim and a long-press drag to move the overlay in time. The track menu's Hide or Show changes visibility, Lock or Unlock controls editing, and Move up or Move down changes order where available.",
                "4. Read the preview notice. Without transitions, normal preview draws one video layer plus titles, graphics and audio; additional overlay videos are export-only. A project containing transitions uses simultaneous video inputs, including overlays, through a different preview path.",
                "5. Overlay > Blend supports Normal only. Screen and Multiply are disabled and also block export if present in an older draft. Make a short export to check overlay placement and timing instead of treating the ordinary one-video preview as a complete composite.",
            ),
        ),
        HelpArticle(
            id = "guide-audio-voice",
            category = HelpCategory.GUIDES,
            title = "Mix source sound, music and a voice take",
            paragraphs = listOf(
                "1. Select a video with sound and open Audio > Volume. Set the clip's Volume or Mute clip. Above 100% boosts sound and can distort loud sections; reduce competing clips rather than raising everything.",
                "2. To edit a video's sound on its own lane, use Audio > Extract. This creates an audio clip using the source and mutes the video's sound to avoid doubling it. It does not separate vocals from music or change the original recording.",
                "3. Move the playhead and use Audio > Add music to choose an authorized audio file. Wait for import, then trim or move the new clip on its audio lane. Check its start against the video; Studio does not automatically detect speech or lower music around it.",
                "4. Select the source, music or voice clip and open Audio > Fade. Set Fade in and Fade out, then release the slider to hear the committed result. Fades use 0.1-second steps, each at most ten seconds, and together must fit inside the clip.",
                "5. To record, set the playhead and tap Audio > Record voice. Read the microphone explanation and allow permission only if you want this optional feature. Playback pauses; there is no live recording monitor or countdown.",
                "6. Tap Stop to keep a usable take as a Voice clip, or Cancel to discard the active take. Backgrounding Corto stops recording; another app using the microphone or a storage/length limit can also interrupt it. Review a kept partial take, and use the offered Discard if you do not want it. Recording never resumes automatically.",
                "7. Press Play to check the mix after editing. If something is silent, inspect both Audio > Mute or Mute clip and the track menu's Mute or Unmute; audio-track Solo can silence other lanes until Solo off. Finish or cancel recording before starting Export.",
            ),
        ),
        HelpArticle(
            id = "guide-transitions",
            category = HelpCategory.GUIDES,
            title = "Add transitions without changing timing",
            paragraphs = listOf(
                "1. Place two touching video clips on the main track and set both to normal speed (1x) with Speed. A transition is for an adjacent video join, not an overlay, title or gap.",
                "2. Leave trimmed source handles: trim the end of the first video and the start of the second. Whole untrimmed files usually have none. Trim handles... offers an explicit confirmation to trim only the missing footage and apply the transition together; read the shorter video length and downstream movement before accepting. Undo reverses all of it. No originals are changed. Remove an existing transition before changing its trims.",
                "3. Tap the + at the join, or select a main clip and open Transitions > Between clips. Selection normally hides join targets to protect trim handles; opening Transitions shows them again. Use Previous join and Next join when joins are crowded.",
                "4. Choose from the 12 styles, including Cross-dissolve, fades through black or white, wipes, Slide left, Zoom in, Spin, Blur dissolve, Circle reveal, Pixel dissolve and Venetian blinds. Enter Duration (seconds): 0.1 to 2 seconds, no longer than the exact maximum. Source handles and half of the neighbouring clip's duration limit the two sides of the window.",
                "5. If the value is invalid, edit it or explicitly tap Use maximum duration. That button fills the value; it does not apply it. The Apply & preview button stays below the scrolling settings. Tap it to commit and play the join. The Applied summary identifies what is saved; Close never applies a pending choice.",
                "6. Preview applied replays the saved style from just before the cut using moving source pictures. After handles are prepared, global clocks stay unchanged by the transition itself: project duration, clip positions, titles, stickers and music do not shift. Audio keeps its hard cut at the join, with existing volume, mute and fades; source handles add picture only.",
                "7. Reopen the join to update it with Apply & preview or use Remove. Both are undoable and use normal autosave. If a later trim, speed, split, deletion or reorder would invalidate the join, remove it, make the edit and add a valid transition again.",
            ),
        ),
        HelpArticle(
            id = "guide-export",
            category = HelpCategory.GUIDES,
            title = "Export, find the gallery copy and share",
            paragraphs = listOf(
                "1. Review the whole timeline and finish importing or recording. Tap Export in the top bar. If Export video gives a blocking reason, address that specific issue first; missing media cannot be rendered by ignoring the warning.",
                "2. Choose Resolution, Frame rate and Format. Options include 720p, 1080p or 4K, 24, 30 or 60 fps, and H.264 or H.265. For a compatibility check, start with 720p, 30 fps and H.264; 4K, 60 fps and H.265 depend on the phone's encoder.",
                "3. Read Output as the requested settings, not a guarantee of the source's effective rate. Studio thins source frames rather than creating new ones. For example, a 24 fps request from a 30 fps source can produce 30 fps, and choosing 60 fps does not create missing frames.",
                "4. Tap Start export and keep Corto open until it finishes. Studio exports inside the app process with no foreground service or durable background job. A killed process loses that attempt; it does not resume automatically.",
                "5. Use Cancel export if you need to stop rendering. Cancel removes the partial staging output without changing your project or source files. Once gallery publishing has started, cancellation is no longer accepted so the finished copy is not interrupted halfway.",
                "6. Wait for Export saved and note Saved as. The new video is published to Movies/Corto/ in your device's media library; open your gallery's videos or albums and look for that name. A rendered file is not a gallery success if the final screen reports a save failure.",
                "7. Tap Share on Export saved to open Android's chooser for the completed video, or Close to return to editing. Choosing a receiving app is an external handoff, not confirmation of delivery or upload. Corto adds no compulsory watermark or end card; marks already in your sources remain.",
            ),
        ),
        HelpArticle(
            id = "guide-save-recovery",
            category = HelpCategory.GUIDES,
            title = "Keep projects safe and recover without wiping data",
            paragraphs = listOf(
                "1. Studio autosaves about three seconds after the last edit and attempts another save when you leave the editor. A visible edit or Undo message is not a durable-save acknowledgement; a sudden process stop can lose changes that have not reached storage.",
                "2. Finish typing with Done, allow the autosave interval, then use the editor's back control. Tap the project card to reopen and check important edits. There is no separate Save button or cloud backup account.",
                "3. On the projects home, a card's menu offers Open, Rename, Duplicate and Delete. Duplicate is useful before experimenting, but both projects reference the same sources; it is not a portable backup of their media.",
                "4. If Corto says it could not save, keep your work open. Check free storage without deleting source media, make a small intended edit to trigger another save attempt and watch for further errors. Do not force-stop, clear app storage or uninstall as a repair.",
                "5. A damaged project or one marked needs a newer Corto is preserved rather than overwritten and cannot be opened, renamed or duplicated. Do not delete it if you want to retain recovery possibilities. Report the issue with version and error details, not private project files.",
                "6. Delete asks for confirmation and removes that Studio project, not original videos, imported music or exported videos. Unreferenced app-owned voice takes may be cleaned up. Uninstalling or clearing app storage clears private drafts and voice recordings; exports are finished videos, not editable project backups.",
            ),
        ),
        HelpArticle(
            id = "question-classic",
            category = HelpCategory.QUESTIONS,
            title = "Why is Classic gone, and where are my old projects?",
            paragraphs = listOf(
                "From 0.2.1, Corto uses Studio as its only editor. Classic navigation and its background-export services were removed to keep the shipped editing workflow Studio-only. There is no Classic button to enable and no Classic-to-Studio conversion.",
                "The upgrade does not delete or migrate existing Classic private data, source originals or URI grants. Legacy data remains stored but is not shown as Studio projects. Do not clear app storage or uninstall to make it appear; create a separate Studio edit from your available media if you want to edit there.",
            ),
        ),
        HelpArticle(
            id = "question-offline",
            category = HelpCategory.QUESTIONS,
            title = "Does editing need internet, an account or payment?",
            paragraphs = listOf(
                "These guides and Studio's editing workflow are local. Corto does not require an account and has no ads, billing, analytics uploads or media uploads. Supported files must actually be readable on the device; a saved read grant alone does not download a cloud file.",
                "If the system picker shows a cloud provider that cannot open a file offline, make an authorized local copy using that provider first, then select the copy for a new clip. The provider and any app chosen through Share have their own connectivity and privacy rules.",
                "Corto has no automatic captions, speech recognition, translation or generated-media service. Write titles with Text > Add text and import your own authorized recordings. Optional microphone access is used only for Record voice.",
            ),
        ),
        HelpArticle(
            id = "question-import",
            category = HelpCategory.QUESTIONS,
            title = "Why did only some selected videos import?",
            paragraphs = listOf(
                "The picker accepts up to 20 videos per selection, but a file can still be unreadable, unsupported or unavailable from its provider. Read the import message and check which clips were added. Cancelling the picker does not replace or relink existing clips.",
                "The entire project is capped at 60:00, including content on other lanes. If there is too little time left, import may shorten a clip to fit or skip later files. Trim unwanted material, check the remaining-time readout, then add only the files still needed with Add Media > Add videos.",
            ),
        ),
        HelpArticle(
            id = "question-disabled-controls",
            category = HelpCategory.QUESTIONS,
            title = "Why are Split, Trim or other controls dimmed?",
            paragraphs = listOf(
                "Tap a dimmed action for its reason. Clip tools need an appropriate selected clip: Text > Edit needs a title, Stickers > Animation needs a graphic, and Adjust > Color needs a video. Use the track menu's Unlock if the selected track is locked.",
                "Split needs the playhead inside the clip with at least 100 ms on each side. Adding or lengthening content can also be blocked by the 60:00 cap, busy lanes or an existing transition. Move the playhead, free room or remove the affected transition; do not delete the whole project to enable a tool.",
            ),
        ),
        HelpArticle(
            id = "question-missing-media",
            category = HelpCategory.QUESTIONS,
            title = "How do I recover when a source file cannot be opened?",
            paragraphs = listOf(
                "Keep the project. A moved or deleted file, revoked access or unavailable provider can leave the saved clip pointing to an unreadable source. First check that the original file still exists and can be opened in its provider; reconnect that provider or restore the file if possible.",
                "Studio has no automatic relinking or confirmed replacement picker for existing clips. Add Media > Add videos creates new clips, even if you select a similar file. It does not rewrite old clip references or restore their trims, effects and timing automatically.",
                "If the original reference cannot be made readable, use Duplicate on the home card before rebuilding. In the copy, deliberately remove the unavailable clips, add accessible media and recreate their edit settings. Check the whole timeline before exporting. Do not clear data or uninstall; that discards drafts without repairing sources.",
            ),
        ),
        HelpArticle(
            id = "question-preview",
            category = HelpCategory.QUESTIONS,
            title = "Why is the preview stale, black or behind my edit?",
            paragraphs = listOf(
                "A discrete edit rebuilds the preview composition, and slower decoders can show the previous look while it prepares. Wait briefly, then use Play and Pause to review. Zoom changes timeline scale, not decoder accuracy; a paused frame can be a few frames ahead of the playhead.",
                "If an error banner appears, read it and check source availability first. Studio attempts bounded player recovery rather than retrying forever. After correcting a source or an unsupported setting, the next edit can rebuild the preview; restarting or deleting the project is not the first repair.",
                "For a heavy project, compare a simpler copy or lower-resolution export to identify a device limit. Preview performance is device dependent. Do not treat a stale paused picture as proof that your saved edit vanished, or as an exact frame-timing receipt.",
            ),
        ),
        HelpArticle(
            id = "question-overlay-preview",
            category = HelpCategory.QUESTIONS,
            title = "Why can I select an overlay video but not see it?",
            paragraphs = listOf(
                "Without transitions, normal preview renders one video layer with titles, graphics and audio. It displays an overlay notice because additional video layers are export-only on that path. Selection handles do not mean all video pixels are being previewed.",
                "Check the overlay's timeline interval, track Show state and Overlay > Opacity, then make a short export to inspect it. Transition projects use simultaneous video inputs, including overlays, but that separate path does not remove ordinary preview's limitation. Do not add an unwanted transition just to conceal the notice.",
            ),
        ),
        HelpArticle(
            id = "question-blend",
            category = HelpCategory.QUESTIONS,
            title = "Why are Screen and Multiply unavailable?",
            paragraphs = listOf(
                "Overlay > Blend offers Normal as the supported compositing mode. Screen and Multiply remain disabled because the video compositor cannot produce those blends. Lower Opacity with Normal if ordinary transparency suits your edit.",
                "If an older draft contains Screen or Multiply, preview may show normal blending with a notice while export refuses the unsupported setting. Select the affected video and set Overlay > Blend > Normal. This is an explicit change to the edit, not an automatic conversion of its appearance.",
            ),
        ),
        HelpArticle(
            id = "question-color-input",
            category = HelpCategory.QUESTIONS,
            title = "Why is my HDR or wide-color video rejected?",
            paragraphs = listOf(
                "Studio's current video rendering supports SDR input and rejects HDR or wide-color sources. Selecting H.265 or 4K in Export does not convert their color space, and Color adjustments are not a replacement for HDR-to-SDR conversion.",
                "Keep the original. Obtain an SDR copy from a tool that explicitly supports that conversion, or record a separate SDR video using your camera's settings. Add the supported copy as new media; Studio does not relink the old clip or guarantee the converted copy's color appearance.",
            ),
        ),
        HelpArticle(
            id = "faq-transitions",
            category = HelpCategory.QUESTIONS,
            title = "Why can I not add a transition?",
            paragraphs = listOf(
                "Transitions > Between clips needs adjacent main-track videos that touch without a gap or overlap, both at normal speed (1x). Unlock the main track if necessary. This tool does not transition an audio, title, picture or overlay clip.",
                "Leave extra source footage after the left clip's trim-out and before the right clip's trim-in. The transition uses those handles around the cut; an untrimmed source cannot supply extra footage outside its boundaries. Short clips also restrict the half-windows to half of the neighbouring clip's duration.",
                "Duration must be between 0.1 and 2 seconds and no greater than Maximum at this join. If the maximum cannot reach 0.1 seconds, trim more usable source footage or choose different clips. Use maximum duration fills the exact supported value when offered; you still need Apply & preview.",
            ),
        ),
        HelpArticle(
            id = "question-transition-apply",
            category = HelpCategory.QUESTIONS,
            title = "Why did my transition setting disappear or block another edit?",
            paragraphs = listOf(
                "The Transition panel's pending type and Duration are not saved just by closing it. Apply & preview commits them; Close does not. The fixed Applied summary shows the saved choice. Use maximum duration only fills the field.",
                "An invalid value stays visible instead of being silently clamped. Correct it, read the maximum and press Apply & preview. The button is outside the settings' scrolling area. Use Preview applied to replay the saved effect; simply selecting a chip is not a commit.",
                "A trim, speed change, split, deletion or reorder that would invalidate an applied transition is refused. Use Remove at the affected join, perform the edit and recreate a valid transition. Undo reverses applied changes; it does not commit an abandoned panel draft.",
            ),
        ),
        HelpArticle(
            id = "question-transition-sound",
            category = HelpCategory.QUESTIONS,
            title = "Why does transition sound still cut, and does timing move?",
            paragraphs = listOf(
                "All transition styles are visual transitions centered on the existing cut. They do not shorten the main timeline or move titles, graphics, music and other clips. Their extra source footage supplies picture only.",
                "Audio keeps its hard cut at the join and the existing clip volume, mute and audio fades. A visual dissolve is not an automatic audio crossfade. Use Audio > Fade on the relevant clips if you want to shape their sound manually, then listen to the result.",
                "Apply & preview or Preview applied plays from just before the effect to review pictures and sound. There is no automatic audio crossfade, looping transition or beat matching; check the exported video as well.",
            ),
        ),
        HelpArticle(
            id = "question-graphic-visibility",
            category = HelpCategory.QUESTIONS,
            title = "Why is my title, sticker or picture invisible?",
            paragraphs = listOf(
                "Check that the playhead is inside the graphic or title clip; a new one lasts three seconds. Look for a hidden track and choose Show. For a graphic, check Stickers > Opacity; for text, check Text color and Background opacity in Text > Edit.",
                "Fade, Slide or Pop can hide an element at the start or end of its interval. Play into the middle, or select None under Animate in and Animate out to compare. An oversized or moved element can sit off-canvas, and a higher layer can cover it; inspect its preview handles and layer order before deleting it.",
            ),
        ),
        HelpArticle(
            id = "question-audio-recording",
            category = HelpCategory.QUESTIONS,
            title = "Why is sound silent or voice recording stopped?",
            paragraphs = listOf(
                "Check device playback volume, Audio > Volume and Mute clip, plus the track's Mute or Unmute. An audio lane's Solo can suppress other sound until Solo off. Audio > Extract intentionally mutes the source video's sound to avoid playing it twice.",
                "Record voice is optional. Declining microphone permission leaves the other editing features available. If recording cannot start, check Android's microphone permission or privacy control and whether another app is using the microphone, then explicitly try Record voice again.",
                "Recording stops when Corto goes to the background or loses microphone access, and can stop on storage, length or recorder errors. A usable partial take is kept as a Voice clip with a Discard action; no usable take means nothing is added. Review it before recording again. Studio has no background recording, live monitor or automatic restart.",
            ),
        ),
        HelpArticle(
            id = "question-draft-recovery",
            category = HelpCategory.QUESTIONS,
            title = "Are edits saved immediately, and can a damaged draft recover?",
            paragraphs = listOf(
                "Autosave is debounced by about three seconds after the last edit, with another attempt when leaving the editor. It is not autosave-before-acknowledgement: seeing a successful edit does not prove it reached disk. After a sudden stop, reopening restores the last saved project, not necessarily the last visible edit.",
                "A save failure leaves your work open and reports the problem. Free storage safely and make a small intended edit to trigger another attempt before leaving. A damaged project is kept aside; needs a newer Corto means its schema is not supported by this build. Neither status offers a repair or overwrite button.",
                "Keep affected cards and report the problem through the public issue channel without attaching private drafts or media. Clearing app storage or uninstalling removes private projects and voice takes, so it is not a recovery step. Duplicate references the same media, and a gallery export cannot restore the editable timeline.",
            ),
        ),
        HelpArticle(
            id = "question-export-failure",
            category = HelpCategory.QUESTIONS,
            title = "How do I recover a failed, cancelled or interrupted export?",
            paragraphs = listOf(
                "Read Export failed and, if needed, Show technical details. Close the sheet, correct the stated issue and open Export again. Check source access, unsupported blends or color, free storage and device encoder support. Try 720p, 30 fps and H.264 for a smaller compatibility check rather than removing the project.",
                "Keep Corto open while exporting. There is no foreground export service or persistent export job, so a process kill loses the attempt and there is no automatic resume. Cancel export removes partial staging output; abandoned partials are purged on the next export. These attempts do not edit source originals.",
                "A message that the video was created but could not be saved means gallery publication failed, not success. Check storage, then export again. Only Export saved confirms the published gallery copy; look for its Saved as name in Movies/Corto/. Do not uninstall or delete your draft to fix a failed output.",
            ),
        ),
        HelpArticle(
            id = "question-export-frame-rate",
            category = HelpCategory.QUESTIONS,
            title = "Why does the exported frame rate differ from my choice?",
            paragraphs = listOf(
                "Frame rate and Output in Export video show the request. Studio drops frames in whole-number steps from the fastest video source rate, without repeating or inventing frames. The effective rate can differ: a 30 fps source requested at 24 fps can remain 30 fps.",
                "Choosing 60 fps cannot add detail absent from the source. 4K, 60 fps and H.265 also depend on the device encoder and can fail or use a lower setting. Review the saved file in a player that reports its actual properties instead of assuming the request is the measured result.",
            ),
        ),
        HelpArticle(
            id = "question-rating-support",
            category = HelpCategory.QUESTIONS,
            title = "How do Rate us and public issue reports work?",
            paragraphs = listOf(
                "Rate us opens the external Play Store or a browser. Those apps use their own connectivity, account and availability rules; an offline device or unavailable store can prevent the listing from opening. That does not stop Studio editing or these local guides.",
                "Corto does not use in-app review quotas, automatic rating prompts or a screen that requires a rating to continue. Rating is optional and does not unlock tools or export. If the store is unavailable, continue editing and try the external listing later if you wish.",
                "For a reproducible problem, use Corto's public issue channel. Include the app version, Android version, device model, relevant control names, steps and the error text. Public reports are visible to others: do not post private videos, audio, photos, project files or identifying paths, and review technical details before sharing them.",
            ),
        ),
    )

    fun search(category: HelpCategory, query: String): List<HelpArticle> {
        val terms = query.split(Regex("[\\s\\p{Z}]+")).filter { it.isNotEmpty() }
        return articles.filter { article ->
            article.category == category && terms.all { term ->
                article.title.contains(term, ignoreCase = true) ||
                    article.paragraphs.any { it.contains(term, ignoreCase = true) }
            }
        }
    }
}
