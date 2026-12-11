package git.artdeell.mojo.fragments;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import git.artdeell.mojo.MojoApplication;
import git.artdeell.mojo.R;
import git.artdeell.mojo.Tools;
import git.artdeell.mojo.filemanager.ContentFiles;
import git.artdeell.mojo.filemanager.ContentLoader;
import git.artdeell.mojo.instances.Instance;
import git.artdeell.mojo.instances.Instances;
import git.artdeell.mojo.utils.Fluid;
import git.artdeell.mojo.utils.M3Dialog;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Kelola mod, texture pack, world, dan shader milik instance yang dipilih di menu utama. */
public class FileManagerFragment extends Fragment {
    public static final String TAG = "FileManagerFragment";
    private static final String STATE_TAB = "tab";

    private static final int[] TAB_IDS = {R.id.fm_tab_mods, R.id.fm_tab_textures, R.id.fm_tab_worlds, R.id.fm_tab_shaders};
    private static final int[] TAB_ICONS = {R.drawable.ic_m3_mod, R.drawable.ic_m3_paint, R.drawable.ic_m3_globe, R.drawable.ic_m3_bulb};
    private static final int[] IMPORT_LABELS = {R.string.fm_import_mod, R.string.fm_import_texture, R.string.fm_import_world, R.string.fm_import_shader};

    private int mTab = ContentFiles.MODS;
    private int mGeneration;
    private File mGameDir;
    private boolean mBusy;
    /** Baris yang masih akan memainkan animasi masuk, sama seperti menu Download */
    private static final int ENTRANCE_ROWS = 8;
    private boolean mEntrancePending;
    private int mAnimLeft;
    private String mPopName;
    private final List<ContentLoader.Item> mAll = new ArrayList<>();
    private final List<ContentLoader.Item> mShown = new ArrayList<>();
    private final Adapter mAdapter = new Adapter();
    private EditText mSearch;
    private TextView mStatus, mImport, mInstanceName;

    private final ActivityResultLauncher<String[]> mPicker =
            registerForActivityResult(new ActivityResultContracts.OpenMultipleDocuments(), this::importFiles);

    public FileManagerFragment() {
        super(R.layout.fragment_file_manager);
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) mTab = savedInstanceState.getInt(STATE_TAB, ContentFiles.MODS);
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_TAB, mTab);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        mSearch = view.findViewById(R.id.fm_search);
        mStatus = view.findViewById(R.id.fm_status);
        mImport = view.findViewById(R.id.fm_import);
        mInstanceName = view.findViewById(R.id.fm_instance);
        RecyclerView list = view.findViewById(R.id.fm_list);
        list.setLayoutManager(new LinearLayoutManager(requireContext()));
        list.setAdapter(mAdapter);

        for (int i = 0; i < TAB_IDS.length; i++) {
            final int tab = i;
            view.findViewById(TAB_IDS[i]).setOnClickListener(v -> {
                if (mTab == tab) return;
                mTab = tab;
                Fluid.pop(v);
                mEntrancePending = true;
                mAnimLeft = 0;
                mPopName = null;
                mSearch.setText("");
                mAll.clear();
                filter();
                reload();
            });
        }
        mSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { filter(); }
        });
        mImport.setOnClickListener(v -> {
            if (mGameDir == null) toast(getString(R.string.no_instance));
            else if (!mBusy) mPicker.launch(new String[]{"*/*"});
        });

        mEntrancePending = true;
        Fluid.pressAll(view);
        Fluid.staggerChildren((ViewGroup) view, 0);
    }

    @Override
    public void onResume() {
        super.onResume();
        reload();
    }

    private void reload() {
        View root = getView();
        if (root == null) return;
        for (int i = 0; i < TAB_IDS.length; i++) {
            View tab = root.findViewById(TAB_IDS[i]);
            tab.setBackgroundResource(i == mTab ? R.drawable.ui_tab_on : R.drawable.m3_nav_off);
        }
        mImport.setText(mBusy ? R.string.fm_working : IMPORT_LABELS[mTab]);
        if (mAll.isEmpty()) showStatus(getString(R.string.m3_loading));

        final int generation = ++mGeneration;
        final int tab = mTab;
        MojoApplication.sExecutorService.execute(() -> {
            Instance instance = Instances.loadSelectedInstance();
            File gameDir = instance == null ? null : instance.getGameDirectory();
            String name = instance == null ? "" : instance.name == null || instance.name.isEmpty()
                    ? instance.versionId : instance.name;
            List<ContentLoader.Item> items = gameDir == null ? new ArrayList<>() : ContentLoader.load(gameDir, tab);
            Tools.runOnUiThread(() -> {
                if (getView() == null || generation != mGeneration) return;
                mGameDir = gameDir;
                mInstanceName.setText(gameDir == null ? getString(R.string.no_instance) : getString(R.string.fm_instance, name));
                mAll.clear();
                mAll.addAll(items);
                if (mEntrancePending) {
                    mEntrancePending = false;
                    mAnimLeft = ENTRANCE_ROWS;
                }
                filter();
            });
        });
    }

    private void filter() {
        String query = mSearch.getText().toString().trim().toLowerCase(Locale.ROOT);
        mShown.clear();
        for (ContentLoader.Item item : mAll) {
            if ((item.title + " " + item.entry.name()).toLowerCase(Locale.ROOT).contains(query)) mShown.add(item);
        }
        mAdapter.notifyDataSetChanged();
        showStatus(mShown.isEmpty() ? getString(R.string.fm_empty) : null);
    }

    private void showStatus(@Nullable String text) {
        mStatus.setText(text);
        mStatus.setVisibility(text == null ? View.GONE : View.VISIBLE);
    }

    private void toast(String text) {
        Context context = getContext();
        if (context != null) Toast.makeText(context, text, Toast.LENGTH_LONG).show();
    }

    private void toggle(ContentLoader.Item item) {
        if (mBusy || mGameDir == null) return;
        try {
            ContentFiles.toggle(mGameDir, mTab, item.entry);
            mPopName = item.entry.name();
        } catch (IOException e) {
            toast(e.getMessage());
        }
        reload();
    }

    private void confirmDelete(ContentLoader.Item item) {
        if (mBusy) return;
        M3Dialog.confirm(requireContext(), getString(R.string.fm_delete_title, item.title),
                getString(mTab == ContentFiles.WORLDS ? R.string.fm_delete_world : R.string.fm_delete_message),
                getString(R.string.fm_delete), () -> runBusy(() -> {
                    ContentFiles.delete(item.entry.file);
                    return null;
                }));
    }

    private interface Job {
        /** @return pesan untuk ditampilkan, atau null */
        String run() throws IOException;
    }

    private void runBusy(Job job) {
        mBusy = true;
        reload();
        Context app = requireContext().getApplicationContext();
        MojoApplication.sExecutorService.execute(() -> {
            String message;
            try {
                message = job.run();
            } catch (IOException | RuntimeException e) {
                message = e.getMessage();
            }
            final String result = message;
            Tools.runOnUiThread(() -> {
                mBusy = false;
                if (result != null) Toast.makeText(app, result, Toast.LENGTH_LONG).show();
                reload();
            });
        });
    }

    private void importFiles(List<Uri> uris) {
        if (uris == null || uris.isEmpty()) return;
        Context app = requireContext().getApplicationContext();
        final int tab = mTab;
        runBusy(() -> {
            Instance instance = Instances.loadSelectedInstance();
            if (instance == null) return app.getString(R.string.no_instance);
            File gameDir = instance.getGameDirectory();
            int done = 0;
            StringBuilder errors = new StringBuilder();
            for (Uri uri : uris) {
                try {
                    importOne(app, gameDir, tab, uri);
                    done++;
                } catch (IOException | RuntimeException e) {
                    errors.append('\n').append(e.getMessage());
                }
            }
            return app.getString(R.string.fm_imported, done) + errors;
        });
    }

    private static void importOne(Context context, File gameDir, int tab, Uri uri) throws IOException {
        String name = Tools.getFileName(context, uri);
        if (name == null) throw new IOException("Nama file tidak terbaca");
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException(name + ": tidak bisa dibuka");
            if (tab != ContentFiles.WORLDS) {
                ContentFiles.importFile(gameDir, tab, name, in);
                return;
            }
            File zip = File.createTempFile("world", ".zip", context.getCacheDir());
            try {
                try (OutputStream out = new FileOutputStream(zip)) {
                    byte[] buffer = new byte[16384];
                    int read;
                    while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
                }
                ContentFiles.importWorld(gameDir, name, zip, new File(gameDir, ".import-" + System.nanoTime()));
            } finally {
                zip.delete();
            }
        }
    }

    private class Adapter extends RecyclerView.Adapter<Holder> {
        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_file_manager, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            ContentLoader.Item item = mShown.get(position);
            holder.title.setText(item.title);
            holder.desc.setText(item.description);
            if (item.icon != null) holder.icon.setImageBitmap(item.icon);
            else holder.icon.setImageResource(TAB_ICONS[mTab]);
            holder.toggle.setText(item.entry.enabled ? "ON" : "OFF");
            holder.toggle.setBackgroundResource(item.entry.enabled ? R.drawable.fm_on : R.drawable.fm_off);
            holder.toggle.setOnClickListener(v -> toggle(item));
            holder.delete.setOnClickListener(v -> confirmDelete(item));
            Fluid.pressAll(holder.itemView);
            holder.toggle.animate().cancel();
            holder.toggle.setScaleX(1f);
            holder.toggle.setScaleY(1f);
            if (item.entry.name().equals(mPopName)) {
                mPopName = null;
                Fluid.pop(holder.toggle);
            }
            if (mAnimLeft > 0) {
                mAnimLeft--;
                Fluid.itemIn(holder.itemView, position);
            } else {
                Fluid.settle(holder.itemView);
            }
        }

        @Override
        public int getItemCount() {
            return mShown.size();
        }
    }

    private static class Holder extends RecyclerView.ViewHolder {
        final ImageView icon;
        final TextView title, desc, toggle;
        final View delete;

        Holder(View view) {
            super(view);
            icon = view.findViewById(R.id.fm_item_icon);
            title = view.findViewById(R.id.fm_item_title);
            desc = view.findViewById(R.id.fm_item_desc);
            toggle = view.findViewById(R.id.fm_item_toggle);
            delete = view.findViewById(R.id.fm_item_delete);
        }
    }
}
