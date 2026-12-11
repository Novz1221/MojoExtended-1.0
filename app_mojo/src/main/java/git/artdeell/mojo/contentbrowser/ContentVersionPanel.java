package git.artdeell.mojo.contentbrowser;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import git.artdeell.mojo.MojoApplication;
import git.artdeell.mojo.R;
import git.artdeell.mojo.Tools;
import git.artdeell.mojo.utils.Fluid;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Flat list of release, beta and alpha files; tapping one downloads it. */
public final class ContentVersionPanel {

    public interface Host {
        /** Called on a background thread. @return {gameVersion, loader} of the selected instance, entries may be null */
        String[] preferredTarget();

        void onFilePicked(ContentApi.Item item, ContentApi.FileVersion file);

        void onVisibilityChanged(boolean open);
    }

    private final Fragment mFragment;
    private final View mRoot;
    private final Host mHost;
    private final TextView mStatus, mNote;
    private final RecyclerView mList;
    private final Adapter mAdapter = new Adapter();
    private final List<ContentApi.FileVersion> mFiles = new ArrayList<>();

    private ContentApi.Item mItem;
    private boolean mOpen;
    private int mGeneration;

    public ContentVersionPanel(Fragment fragment, View root, Host host) {
        mFragment = fragment;
        mRoot = root;
        mHost = host;
        mStatus = root.findViewById(R.id.ver_status);
        mNote = root.findViewById(R.id.ver_note);
        mList = root.findViewById(R.id.ver_list);
        mList.setLayoutManager(new LinearLayoutManager(root.getContext()));
        mList.setAdapter(mAdapter);
        root.findViewById(R.id.ver_back).setOnClickListener(v -> hide());
    }

    public boolean isOpen() {
        return mOpen;
    }

    public void hide() {
        if (!mOpen) return;
        mOpen = false;
        mGeneration++;
        mRoot.setVisibility(View.GONE);
        mHost.onVisibilityChanged(false);
    }

    public void open(ContentApi.Item item) {
        Context context = mRoot.getContext();
        mItem = item;
        mOpen = true;
        final int generation = ++mGeneration;
        mFiles.clear();
        mAdapter.notifyDataSetChanged();
        mNote.setVisibility(View.GONE);
        mStatus.setText(R.string.m3_loading);
        mStatus.setVisibility(View.VISIBLE);
        mRoot.setVisibility(View.VISIBLE);
        mHost.onVisibilityChanged(true);
        Fluid.enter(mRoot, 0);

        final String key = context.getString(R.string.curseforge_api_key);
        MojoApplication.sExecutorService.execute(() -> {
            String[] target = mHost.preferredTarget();
            List<ContentApi.FileVersion> files = ContentApi.allVersions(key, item);
            Tools.runOnUiThread(() -> {
                if (!alive(generation)) return;
                if (files == null) {
                    mStatus.setText(R.string.m3_load_failed);
                    return;
                }
                show(files, target);
            });
        });
    }

    private boolean alive(int generation) {
        return mOpen && generation == mGeneration && mFragment.isAdded() && mFragment.getView() != null;
    }

    /** Only files matching the target game version (and loader, for mods) so a tap installs a usable file. */
    private void show(List<ContentApi.FileVersion> files, String[] target) {
        String version = target[0];
        String loader = ContentApi.TYPE_MOD.equals(mItem.type) ? target[1] : null;
        List<ContentApi.FileVersion> matching = new ArrayList<>();
        for (ContentApi.FileVersion file : files) {
            if (version != null && !version.isEmpty() && !file.gameVersions.contains(version)) continue;
            // Quilt can also run Fabric mods
            if (loader != null && !file.loaders.isEmpty() && !file.loaders.contains(loader)
                    && !("quilt".equals(loader) && file.loaders.contains("fabric"))) continue;
            matching.add(file);
        }
        if (matching.isEmpty() && !files.isEmpty()) {
            String wanted = (version == null ? "" : version) + (loader == null ? "" : " " + loader);
            mNote.setText(mRoot.getContext().getString(R.string.ui_no_match, wanted.trim()));
            mNote.setVisibility(View.VISIBLE);
            matching.addAll(files);
        }
        Collections.sort(matching, (a, b) -> Long.compare(b.published, a.published));
        mFiles.addAll(matching);
        mAdapter.notifyDataSetChanged();
        mList.scrollToPosition(0);
        mStatus.setText(R.string.m3_no_results);
        mStatus.setVisibility(mFiles.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private static String gameInfo(ContentApi.FileVersion file) {
        StringBuilder info = new StringBuilder();
        if (!file.gameVersions.isEmpty()) {
            String first = file.gameVersions.get(0);
            String last = file.gameVersions.get(file.gameVersions.size() - 1);
            info.append(first.equals(last) ? first : first + " - " + last);
        }
        if (!file.loaders.isEmpty() && !file.loaders.contains("minecraft")) info.append(' ').append(android.text.TextUtils.join("/", file.loaders));
        return info.toString().trim();
    }

    private final class Adapter extends RecyclerView.Adapter<FileHolder> {
        @NonNull
        @Override
        public FileHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new FileHolder(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_dl_vfile, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull FileHolder h, int position) {
            final ContentApi.FileVersion file = mFiles.get(position);
            String letter;
            int color;
            switch (file.releaseType) {
                case ContentApi.RELEASE_ALPHA:
                    letter = "A";
                    color = 0xFF888888;
                    break;
                case ContentApi.RELEASE_BETA:
                    letter = "B";
                    color = 0xFFF4B445;
                    break;
                default:
                    letter = "R";
                    color = 0xFF1ED91E;
                    break;
            }
            h.letter.setText(letter);
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(color);
            h.letter.setBackground(circle);
            h.title.setText(mItem.title);
            h.version.setText(file.name + "\n" + gameInfo(file));
            h.itemView.setOnClickListener(v -> mHost.onFilePicked(mItem, file));
        }

        @Override
        public int getItemCount() {
            return mFiles.size();
        }
    }

    private static final class FileHolder extends RecyclerView.ViewHolder {
        final TextView letter, title, version;

        FileHolder(@NonNull View itemView) {
            super(itemView);
            letter = itemView.findViewById(R.id.vf_letter);
            title = itemView.findViewById(R.id.vf_title);
            version = itemView.findViewById(R.id.vf_version);
        }
    }
}
