package git.artdeell.mojo.filemanager;

import android.graphics.Bitmap;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Daftar isi folder beserta nama, deskripsi, dan ikonnya. Jalankan di thread latar. */
public final class ContentLoader {
    public static final class Item {
        public final ContentFiles.Entry entry;
        public final String title, description;
        public final Bitmap icon;

        private Item(ContentFiles.Entry entry, ContentMeta meta) {
            this.entry = entry;
            title = meta.title;
            description = meta.description;
            icon = meta.icon;
        }
    }

    private ContentLoader() {}

    public static List<Item> load(File gameDir, int type) {
        List<Item> items = new ArrayList<>();
        for (ContentFiles.Entry entry : ContentFiles.list(gameDir, type)) {
            items.add(new Item(entry, ContentMeta.read(type, entry)));
        }
        return items;
    }
}
