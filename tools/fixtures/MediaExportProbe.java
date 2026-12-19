package dev.foxtok.runtime;

import android.app.Activity;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.MediaStore.MediaColumns;
import android.util.Log;
import android.widget.TextView;
import java.io.*;
import java.util.*;

public final class MediaExportProbe extends Activity {
    private final List<Uri> created = new ArrayList<>();

    private Uri input(String name, boolean video) throws Exception {
        ContentValues values = new ContentValues();
        values.put(MediaColumns.IS_PENDING, 1);
        values.put(MediaColumns.DISPLAY_NAME, name + (video ? ".mp4" : ".png"));
        values.put(MediaColumns.MIME_TYPE, video ? "video/mp4" : "image/png");
        Uri uri = getContentResolver().insert(video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI :
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        created.add(uri);
        try (InputStream in = getAssets().open(name);
             OutputStream out = getContentResolver().openOutputStream(uri)) {
            in.transferTo(out);
        }
        try {
            new MediaExport(this, uri, video, "probe", "date", "", created::add);
            throw new AssertionError("Pending file accepted");
        } catch (IOException expected) {}
        values.clear();
        values.put(MediaColumns.IS_PENDING, 0);
        if (getContentResolver().update(uri, values, null, null) != 1) throw new AssertionError();
        return uri;
    }

    private void verify(Uri uri, String label, String folder, String extension) throws Exception {
        try (Cursor c = getContentResolver().query(uri, new String[]{MediaColumns.DISPLAY_NAME,
                MediaColumns.RELATIVE_PATH, MediaColumns.IS_PENDING}, null, null, null)) {
            if (!c.moveToFirst() || !c.getString(0).endsWith(extension) || !folder.equals(c.getString(1)) ||
                    c.getInt(2) != 0) throw new AssertionError(label);
            if (label.equals("audio") && !c.getString(0).startsWith("Мой_")) throw new AssertionError("prefix");
            Log.i("ExportProbe", label + " " + c.getString(1) + c.getString(0));
        }
        try (InputStream in = getContentResolver().openInputStream(uri);
             FileOutputStream out = openFileOutput(label, MODE_PRIVATE)) {
            if (in.transferTo(out) == 0) throw new AssertionError("empty result");
        }
    }

    private void exercise() throws Exception {
        Uri mp4 = input("clip", true);
        MediaExport export = new MediaExport(this, mp4, true, "Probe40", "custom", "Мой", created::add);
        export.copy();
        export.audio();
        export.cover(90);
        verify(created.get(1), "video", "Movies/Probe40/", ".mp4");
        verify(created.get(2), "audio", "Music/Probe40/", ".m4a");
        verify(created.get(3), "cover", "Pictures/Probe40/", ".jpg");
        Uri png = input("photo", false);
        MediaExport photo = new MediaExport(this, png, false, "../", "original", "", created::add);
        photo.copy();
        photo.copy();
        verify(created.get(5), "image", "Pictures/FoxTok/", ".png");
        verify(created.get(6), "again", "Pictures/FoxTok/", ".png");
        if (created.get(6).equals(created.get(5))) throw new AssertionError("collision");
        MediaExport silent = new MediaExport(this, input("silent", true), true, "probe", "date", "", created::add);
        try { silent.audio(); throw new AssertionError("silent audio"); }
        catch (IOException expected) {}
        Thread.currentThread().interrupt();
        try { export.copy(); throw new AssertionError("cancelled copy"); }
        catch (IOException expected) {
            if (!"cancelled".equals(expected.getMessage())) throw expected;
        } finally { Thread.interrupted(); }
        if (created.size() != 8) throw new AssertionError("unexpected publication");
        Uri collection = MediaStore.setIncludePending(MediaStore.Video.Media.EXTERNAL_CONTENT_URI);
        try (Cursor c = getContentResolver().query(collection, new String[]{MediaColumns._ID},
                MediaColumns.OWNER_PACKAGE_NAME + "=? AND " + MediaColumns.IS_PENDING + "=1",
                new String[]{getPackageName()}, null)) {
            if (c.moveToFirst()) throw new AssertionError("orphaned pending output");
        }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView status = new TextView(this);
        setContentView(status);
        new Thread(() -> {
            try {
                try { exercise(); }
                finally {
                    for (Uri uri : created) getContentResolver().delete(uri, null, null);
                }
                runOnUiThread(() -> status.setText("export passed"));
            } catch (Throwable e) {
                Log.e("ExportProbe", "error", e);
                runOnUiThread(() -> status.setText(e.toString()));
            }
        }).start();
    }
}
