package org.libreframe.app;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;

public class FixtureMediaProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) {
        if (uri.getLastPathSegment() != null && uri.getLastPathSegment().endsWith(".srt")) return "application/x-subrip";
        if (uri.getLastPathSegment() != null && uri.getLastPathSegment().endsWith(".vtt")) return "text/vtt";
        if (uri.getLastPathSegment() != null && uri.getLastPathSegment().endsWith(".png")) return "image/png";
        return uri.getLastPathSegment() != null && uri.getLastPathSegment().endsWith(".m4a") ? "audio/mp4" : "video/mp4";
    }
    @Override public Uri canonicalize(Uri uri) {
        String name = uri.getLastPathSegment();
        return isRenderFixture(name) ? Uri.parse("content://org.libreframe.app.test.media/" + name) : null;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        String name = uri.getLastPathSegment();
        String[] columns = projection != null ? projection
                : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        File file = "offline.mp4".equals(name) ? null : fixture(name);
        MatrixCursor cursor = new MatrixCursor(columns);
        Object[] values = new Object[columns.length];
        for (int i = 0; i < columns.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(columns[i])) values[i] = name;
            if (OpenableColumns.SIZE.equals(columns[i]) && file != null) values[i] = file.length();
        }
        cursor.addRow(values);
        return cursor;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new IllegalStateException("Source media opened for writing.");
        if ("offline.mp4".equals(uri.getLastPathSegment())) throw new FileNotFoundException("Fixture provider unavailable.");
        return ParcelFileDescriptor.open(fixture(uri.getLastPathSegment()), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public int delete(Uri uri, String selection, String[] args) {
        throw new IllegalStateException("Original source media must never be deleted.");
    }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }

    @Override public synchronized Bundle call(String method, String name, Bundle extras) {
        if (!"publishCorpus".equals(method)) throw new UnsupportedOperationException();
        if (!"org.libreframe.app".equals(getCallingPackage())) throw new SecurityException("Unexpected corpus publisher.");
        if (!Arrays.asList("corpus-rotate90-mono.mp4", "corpus-rotate270-stereo.mp4").contains(name)
                && !isRenderFixture(name)) {
            throw new IllegalArgumentException("Invalid corpus destination.");
        }
        ParcelFileDescriptor source = extras == null ? null : extras.getParcelable("source");
        if (source == null) throw new IllegalArgumentException("Missing corpus descriptor.");
        File temporary = new File(getContext().getFilesDir(), name + ".new");
        File destination = new File(getContext().getFilesDir(), name);
        boolean created = false;
        try (ParcelFileDescriptor.AutoCloseInputStream input = new ParcelFileDescriptor.AutoCloseInputStream(source)) {
            created = temporary.createNewFile();
            if (!created) throw new IOException("Corpus staging file already exists.");
            try (FileOutputStream output = new FileOutputStream(temporary)) {
                byte[] bytes = new byte[8192];
                int total = 0;
                int count;
                while ((count = input.read(bytes)) != -1) {
                    total += count;
                    if (total > 4 * 1024 * 1024) throw new IOException("Corpus fixture exceeds its size bound.");
                    output.write(bytes, 0, count);
                }
                if (total == 0) throw new IOException("Empty corpus fixture.");
                output.getFD().sync();
            }
            if (!temporary.renameTo(destination)) throw new IOException("Cannot publish corpus fixture.");
            Bundle result = new Bundle();
            result.putBoolean("published", true);
            return result;
        } catch (IOException error) {
            throw new IllegalStateException("Could not publish composed corpus fixture.", error);
        } finally {
            if (created && temporary.exists() && !temporary.delete()) {
                throw new IllegalStateException("Could not remove corpus staging file.");
            }
        }
    }

    private synchronized File fixture(String name) {
        if (!Arrays.asList("long.mp4", "short.mp4", "gops.mp4", "invalid.mp4",
                "corpus-landscape.mp4", "corpus-portrait.mp4", "corpus-rotate90.mp4", "corpus-rotate270.mp4",
                "corpus-rotate90-mono.mp4", "corpus-rotate270-stereo.mp4",
                "corpus-rotate180.mp4", "corpus-short.mp4", "corpus-short-two-frame.mp4").contains(name)
                && !isRenderFixture(name)) {
            throw new IllegalArgumentException("Unknown fixture.");
        }
        File file = new File(getContext().getFilesDir(), name);
        if (!file.exists()) {
            if (isRenderFixture(name)) throw new IllegalStateException("Render fixture has not been published.");
            try {
                if ("invalid.mp4".equals(name)) {
                    try (FileOutputStream stream = new FileOutputStream(file)) {
                        stream.write(new byte[]{1, 2, 3});
                    }
                } else if (name.startsWith("corpus-")) {
                    encodeCorpus(file, name);
                } else if ("gops.mp4".equals(name)) {
                    encodeVideo(file, 60, false, true);
                } else {
                    encodeVideo(file, "long.mp4".equals(name) ? 60 : 15);
                }
            } catch (IOException error) {
                throw new IllegalStateException("Could not encode synthetic fixture.", error);
            }
        }
        return file;
    }

    private static boolean isRenderFixture(String name) {
        return name != null && (name.matches("render-[ab](-r(90|180|270))?(-(mono|stereo))?(-unlabelled)?\\.mp4")
                || name.matches("render-graphic-[123]\\.png")
                || name.matches("render-music-(mono|stereo)\\.m4a")
                || "render-f35-music-stereo.m4a".equals(name)
                || "render-f35-second-stereo.m4a".equals(name)
                || "render-speed-aligned-stereo.mp4".equals(name)
                || "render-picture.mp4".equals(name)
                || "caption-input.srt".equals(name)
                || "caption-input.vtt".equals(name)
                || "render-envelope-a.mp4".equals(name)
                || "render-envelope-b.mp4".equals(name)
                || "render-envelope-music.m4a".equals(name));
    }

    private void encodeVideo(File file, int frames) throws IOException {
        encodeVideo(file, frames, false);
    }

    static void encodeReferenceVideo(File file) throws IOException {
        encodeVideo(file, ReferenceSignal.TOTAL_SECONDS * 30, true);
    }

    private static void encodeVideo(File file, int frames, boolean reference) throws IOException {
        encodeVideo(file, frames, reference, false);
    }

    private static void encodeVideo(File file, int frames, boolean reference, boolean requestSync) throws IOException {
        encodeVideo(file, frames, reference, requestSync, 64, 64, 0, reference);
    }

    private void encodeCorpus(File file, String name) throws IOException {
        int[] spec;
        switch (name) {
            case "corpus-landscape.mp4": spec = new int[]{1920, 1080, 0, 60}; break;
            case "corpus-portrait.mp4": spec = new int[]{1080, 1920, 0, 60}; break;
            case "corpus-rotate90.mp4": spec = new int[]{1280, 720, 90, 60}; break;
            case "corpus-rotate270.mp4": spec = new int[]{1280, 720, 270, 60}; break;
            case "corpus-rotate180.mp4": spec = new int[]{640, 480, 180, 60}; break;
            case "corpus-short.mp4": spec = new int[]{64, 64, 0, 1}; break;
            case "corpus-short-two-frame.mp4": spec = new int[]{64, 64, 0, 2}; break;
            default: throw new IllegalArgumentException("Unknown corpus fixture.");
        }
        encodeVideo(file, spec[3], false, true, spec[0], spec[1], spec[2], true);
    }

    private static void encodeVideo(File file, int frames, boolean reference, boolean requestSync,
            int width, int height, int rotation, boolean baseline) throws IOException {
        MediaCodec codec = MediaCodec.createEncoderByType("video/avc");
        MediaMuxer muxer = new MediaMuxer(file.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        boolean codecStarted = false;
        boolean muxerStarted = false;
        try {
            int frameRate = baseline && !reference && frames <= 2 ? 25 : 30;
            MediaFormat format = MediaFormat.createVideoFormat("video/avc", width, height);
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            format.setInteger(MediaFormat.KEY_BIT_RATE, width * height >= 1280 * 720 ? 2000000 : 64000);
            format.setInteger(MediaFormat.KEY_FRAME_RATE, frameRate);
            format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            if (baseline) {
                format.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline);
                format.setInteger(MediaFormat.KEY_LEVEL, width * height > 64 * 64
                        ? MediaCodecInfo.CodecProfileLevel.AVCLevel4 : MediaCodecInfo.CodecProfileLevel.AVCLevel1);
            }
            if (rotation != 0) muxer.setOrientationHint(rotation);
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            codecStarted = true;
            int frame = 0;
            int track = -1;
            boolean inputEnded = false;
            boolean outputEnded = false;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            byte[] pixels = new byte[width * height * 3 / 2];
            long deadline = android.os.SystemClock.elapsedRealtime() + (reference ? 300000 : 30000);
            while (!outputEnded) {
                if (android.os.SystemClock.elapsedRealtime() > deadline) throw new IOException("Fixture encoding timed out.");
                if (!inputEnded) {
                    int input = codec.dequeueInputBuffer(10000);
                    if (input >= 0) {
                        if (frame == frames) {
                            codec.queueInputBuffer(input, 0, 0, frame * 1000000L / frameRate,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputEnded = true;
                        } else {
                            if (requestSync && frame == 30) {
                                android.os.Bundle parameters = new android.os.Bundle();
                                parameters.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
                                codec.setParameters(parameters);
                            }
                            ByteBuffer buffer = codec.getInputBuffer(input);
                            buffer.clear();
                            Arrays.fill(pixels, 0, width * height, reference ? ReferenceSignal.videoLuma(frame) : (byte)(16 + frame));
                            Arrays.fill(pixels, width * height, pixels.length, (byte)128);
                            buffer.put(pixels);
                            codec.queueInputBuffer(input, 0, pixels.length, frame * 1000000L / frameRate, 0);
                            frame++;
                        }
                    }
                }
                int output = codec.dequeueOutputBuffer(info, 10000);
                if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(codec.getOutputFormat());
                    muxer.start();
                    muxerStarted = true;
                } else if (output >= 0) {
                    if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        if (!muxerStarted) throw new IOException("Encoder output before format.");
                        muxer.writeSampleData(track, codec.getOutputBuffer(output), info);
                    }
                    outputEnded = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    codec.releaseOutputBuffer(output, false);
                }
            }
            if (baseline && !reference) {
                // Short 25 fps clips have exact millisecond durations without rounding ambiguity.
                info.set(0, 0, frames * 1000000L / frameRate, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                muxer.writeSampleData(track, ByteBuffer.allocate(0), info);
            }
            muxer.stop();
            muxerStarted = false;
        } finally {
            if (muxerStarted) muxer.stop();
            muxer.release();
            if (codecStarted) codec.stop();
            codec.release();
        }
    }
}
