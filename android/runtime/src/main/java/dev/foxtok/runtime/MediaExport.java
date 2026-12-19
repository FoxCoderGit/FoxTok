package dev.foxtok.runtime;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.provider.MediaStore.MediaColumns;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.function.Consumer;

/** Android 10+. Read one completed local item, publish only completed derivatives. */
final class MediaExport {
    private final Context context;
    private final ContentResolver resolver;
    private final Uri source;
    private final String folder, stem, mime;
    private final Consumer<Uri> published;

    static String segment(String value) {
        String cleaned = value.replaceAll("[^\\p{L}\\p{N} _-]+", "_").trim();
        if (cleaned.codePointCount(0, cleaned.length()) > 48)
            cleaned = cleaned.substring(0, cleaned.offsetByCodePoints(0, 48)).trim();
        return cleaned.isEmpty() || cleaned.matches("[ _-]+") ? "FoxTok" : cleaned;
    }

    static boolean valid(Uri uri, boolean video) {
        return uri != null && "content".equals(uri.getScheme()) && "media".equals(uri.getAuthority()) &&
                uri.getQuery() == null && uri.getFragment() == null && uri.getEncodedPath() != null &&
                uri.getEncodedPath().matches("/external(_primary)?/" + (video ? "video" : "images") + "/media/[1-9][0-9]*");
    }

    MediaExport(Context app, Uri uri, boolean video, String directory, String naming, String prefix,
                Consumer<Uri> published) throws IOException {
        if (!valid(uri, video)) throw new IOException("source");
        context = app;
        source = uri;
        this.published = published;
        resolver = app.getContentResolver();
        folder = "/" + segment(directory) + "/";
        String[] columns = {MediaColumns.OWNER_PACKAGE_NAME, MediaColumns.IS_PENDING,
                MediaColumns.DISPLAY_NAME, MediaColumns.MIME_TYPE};
        try (Cursor c = resolver.query(source, columns, null, null, null)) {
            if (c == null || !c.moveToFirst() || !app.getPackageName().equals(c.getString(0)) ||
                    c.getInt(1) != 0 || c.isNull(2) || c.isNull(3)) throw new IOException("unavailable");
            mime = c.getString(3);
            if (video ? !"video/mp4".equals(mime) :
                    !("image/jpeg".equals(mime) || "image/png".equals(mime) || "image/webp".equals(mime)))
                throw new IOException("type");
            String original = segment(c.getString(2).replaceFirst("\\.[^.]+$", ""));
            String date = new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.ROOT).format(new Date());
            stem = "original".equals(naming) ? original :
                    ("custom".equals(naming) ? segment(prefix) : "FoxTok") + "_" + date;
        }
    }

    private interface Writer { void write(Uri target) throws IOException; }

    private void publish(Uri collection, String directory, String extension, String type, Writer writer)
            throws IOException {
        ContentValues values = new ContentValues();
        values.put(MediaColumns.DISPLAY_NAME, stem + extension);
        values.put(MediaColumns.MIME_TYPE, type);
        values.put(MediaColumns.RELATIVE_PATH, directory + folder);
        values.put(MediaColumns.IS_PENDING, 1);
        Uri output = resolver.insert(collection, values);
        if (output == null) throw new IOException("insert");
        boolean done = false;
        try {
            writer.write(output);
            values.clear();
            values.put(MediaColumns.IS_PENDING, 0);
            if (resolver.update(output, values, null, null) != 1) throw new IOException("publish");
            done = true;
            published.accept(output);
        } finally {
            if (!done) resolver.delete(output, null, null);
        }
    }

    void copy() throws IOException {
        boolean video = mime.equals("video/mp4");
        String extension = video ? ".mp4" : mime.equals("image/jpeg") ? ".jpg" :
                mime.equals("image/png") ? ".png" : ".webp";
        publish(video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                video ? "Movies" : "Pictures", extension, mime, target -> {
            try (InputStream in = resolver.openInputStream(source);
                 OutputStream out = resolver.openOutputStream(target)) {
                if (in == null || out == null) throw new IOException("stream");
                byte[] buffer = new byte[65536];
                long total = 0;
                for (int n; (n = in.read(buffer)) != -1;) {
                    if (Thread.currentThread().isInterrupted()) throw new IOException("cancelled");
                    out.write(buffer, 0, n);
                    total += n;
                }
                if (total == 0) throw new IOException("empty");
            }
        });
    }

    void cover(int quality) throws IOException {
        MediaMetadataRetriever reader = new MediaMetadataRetriever();
        try {
            reader.setDataSource(context, source);
            int width = Integer.parseInt(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            int height = Integer.parseInt(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            if (width <= 0 || height <= 0) throw new IOException("dimensions");
            double scale = Math.min(1d, 1920d / Math.max(width, height));
            Bitmap frame = reader.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    Math.max(1, (int) (width * scale)), Math.max(1, (int) (height * scale)));
            if (frame == null) throw new IOException("frame");
            try {
                publish(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "Pictures", ".jpg", "image/jpeg", target -> {
                    try (OutputStream out = resolver.openOutputStream(target)) {
                        if (out == null || !frame.compress(Bitmap.CompressFormat.JPEG, quality, out))
                            throw new IOException("jpeg");
                    }
                });
            } finally {
                frame.recycle();
            }
        } finally {
            reader.release();
        }
    }

    void audio() throws IOException {
        MediaExtractor input = new MediaExtractor();
        try {
            input.setDataSource(context, source, null);
            for (int i = 0; i < input.getTrackCount(); i++) {
                MediaFormat format = input.getTrackFormat(i);
                if (!MediaFormat.MIMETYPE_AUDIO_AAC.equals(format.getString(MediaFormat.KEY_MIME))) continue;
                input.selectTrack(i);
                publish(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, "Music", ".m4a", "audio/mp4", target -> {
                    try (ParcelFileDescriptor file = resolver.openFileDescriptor(target, "rw")) {
                        if (file == null) throw new IOException("output");
                        MediaMuxer mux = new MediaMuxer(file.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                        try {
                            int track = mux.addTrack(format);
                            mux.start();
                            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                            ByteBuffer buffer = ByteBuffer.allocateDirect(256 * 1024);
                            // AAC encoder priming may give the first packet a negative timestamp.
                            if (input.getSampleTrackIndex() < 0) throw new IOException("empty track");
                            long start = input.getSampleTime();
                            do {
                                if (Thread.currentThread().isInterrupted() || input.getSampleSize() > buffer.capacity() ||
                                        (input.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_ENCRYPTED) != 0)
                                    throw new IOException("unsupported sample");
                                int length = input.readSampleData(buffer, 0);
                                if (length <= 0) throw new IOException("sample");
                                info.set(0, length, input.getSampleTime() - start, MediaCodec.BUFFER_FLAG_KEY_FRAME);
                                mux.writeSampleData(track, buffer, info);
                            } while (input.advance());
                            mux.stop();
                        } finally {
                            mux.release();
                        }
                    }
                });
                return;
            }
            throw new IOException("no AAC");
        } finally {
            input.release();
        }
    }
}
