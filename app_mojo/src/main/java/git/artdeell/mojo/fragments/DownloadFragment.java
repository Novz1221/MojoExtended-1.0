package git.artdeell.mojo.fragments;

import android.content.Context;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.kdt.mcgui.ProgressLayout;

import git.artdeell.mojo.JVersionList;
import git.artdeell.mojo.MojoApplication;
import git.artdeell.mojo.R;
import git.artdeell.mojo.Tools;
import git.artdeell.mojo.contentbrowser.ContentApi;
import git.artdeell.mojo.contentbrowser.ContentVersionPanel;
import git.artdeell.mojo.contentbrowser.ImageLoader;
import git.artdeell.mojo.extra.ExtraConstants;
import git.artdeell.mojo.utils.Fluid;
import git.artdeell.mojo.extra.ExtraCore;
import git.artdeell.mojo.instances.Instance;
import git.artdeell.mojo.instances.Instances;
import git.artdeell.mojo.utils.DownloadUtils;
import git.artdeell.mojo.utils.FileUtils;
import git.artdeell.mojo.utils.M3Dialog;
import git.artdeell.mojo.utils.profiles.VersionSelectorDialog;


import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Download hub: mods, resource packs, saves and shader packs. */
public class DownloadFragment extends Fragment {
    public static final String TAG = "DownloadFragment";
    public static final String ARG_MODE = "mode";

    private static final int MODE_MOD = 1, MODE_RESOURCE = 2, MODE_SAVES = 3, MODE_SHADER = 4;
    private static final Pattern VERSION_TOKEN = Pattern.compile("\\d+\\.\\d+(?:\\.\\d+)?");

    private int mMode = MODE_MOD;
    private View mPanelContent;
    private final int[] mNavIds = {R.id.nav_mod, R.id.nav_resource, R.id.nav_saves, R.id.nav_shader};

    /** Rows that play the entrance after the list content changes, matches the stagger limit of Fluid.itemIn */
    private static final int ENTRANCE_ROWS = 8;

    // Content list state
    private int mPlatform = ContentApi.PLATFORM_MODRINTH;
    private int mPage = 1;
    private int mTotalPages = 0;
    private int mGeneration = 0;
    private EditText mFilterName;
    private TextView mFilterVersion, mPageText, mContentStatus, mPlatformValue;
    private RecyclerView mContentList;
    private ContentAdapter mContentAdapter;
    private int mContentAnimLeft;
    private final List<ContentApi.Item> mItems = new ArrayList<>();
    private volatile String mTypedVersion = "";
    private ContentVersionPanel mVersionPanel;
    private OnBackPressedCallback mVersionBackCallback;

    public DownloadFragment() {
        super(R.layout.fragment_download);
    }

    private static String type(int mode) {
        switch (mode) {
            case MODE_RESOURCE:
                return ContentApi.TYPE_RESOURCEPACK;
            case MODE_SHADER:
                return ContentApi.TYPE_SHADER;
            case MODE_SAVES:
                return ContentApi.TYPE_SAVES;
            default:
                return ContentApi.TYPE_MOD;
        }
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        mPanelContent = view.findViewById(R.id.panel_content);

        View browse = view.findViewById(R.id.dl_browse);
        View filters = view.findViewById(R.id.dl_filters);

        view.findViewById(R.id.nav_mod).setOnClickListener(v -> setMode(MODE_MOD));
        view.findViewById(R.id.nav_resource).setOnClickListener(v -> setMode(MODE_RESOURCE));
        view.findViewById(R.id.nav_saves).setOnClickListener(v -> setMode(MODE_SAVES));
        view.findViewById(R.id.nav_shader).setOnClickListener(v -> setMode(MODE_SHADER));
        setupContentPanel(view);
        setupVersionPanel(view);
        Fluid.pressAll(view);
        Fluid.stagger(filters, browse);

        // kotak Version otomatis mengikuti instance yang dipilih di menu utama
        Instance selected = Instances.loadSelectedInstance();
        String selectedVersion = selected == null ? null : detectGameVersion(selected.versionId);
        mTypedVersion = selectedVersion == null ? "" : selectedVersion;
        if (selectedVersion != null) mFilterVersion.setText(selectedVersion);

        int startMode = getArguments() == null ? MODE_MOD : getArguments().getInt(ARG_MODE, MODE_MOD);
        setMode(startMode);
    }

    private void setMode(int mode) {
        if (mVersionPanel != null) mVersionPanel.hide();
        mMode = mode;
        mPanelContent.setVisibility(View.VISIBLE);
        Fluid.enter(mPanelContent, 0);
        int selectedNav;
        switch (mode) {
            case MODE_RESOURCE: selectedNav = R.id.nav_resource; break;
            case MODE_SAVES: selectedNav = R.id.nav_saves; break;
            case MODE_SHADER: selectedNav = R.id.nav_shader; break;
            default: selectedNav = R.id.nav_mod; break;
        }
        updateNav(selectedNav);
        if (mode == MODE_SAVES && mPlatform == ContentApi.PLATFORM_MODRINTH
                && ContentApi.hasCurseforgeKey(getString(R.string.curseforge_api_key))) {
            mPlatform = ContentApi.PLATFORM_CURSEFORGE;
        }
        updatePlatform();
        mPage = 1;
        searchContent();
    }

    private void updateNav(int selectedId) {
        View root = getView();
        if (root == null) return;
        Context context = requireContext();
        for (int id : mNavIds) {
            View item = root.findViewById(id);
            boolean selected = id == selectedId;
            item.setBackgroundResource(selected ? R.drawable.ui_tab_on : R.drawable.m3_nav_off);
            if (selected) Fluid.pop(item);
            ImageView icon = item.findViewById(getIconId(id));
            icon.setColorFilter(ContextCompat.getColor(context, selected ? R.color.m3_text : R.color.m3_text_dim));
        }
    }

    private int getIconId(int navId) {
        if (navId == R.id.nav_mod) return R.id.nav_mod_icon;
        if (navId == R.id.nav_resource) return R.id.nav_resource_icon;
        if (navId == R.id.nav_saves) return R.id.nav_saves_icon;
        return R.id.nav_shader_icon;
    }

    // ---------------------------------------------------------------- Mods, packs, saves

    private void setupContentPanel(View view) {
        mFilterName = view.findViewById(R.id.dl_filter_name);
        mFilterVersion = view.findViewById(R.id.dl_filter_version);
        mPageText = view.findViewById(R.id.dl_page_text);
        mContentStatus = view.findViewById(R.id.dl_content_status);
        mPlatformValue = view.findViewById(R.id.dl_platform_value);
        mContentList = view.findViewById(R.id.dl_content_list);
        mContentAdapter = new ContentAdapter();
        mContentList.setLayoutManager(new LinearLayoutManager(requireContext()));
        mContentList.setAdapter(mContentAdapter);

        TextView.OnEditorActionListener searchAction = (v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                mPage = 1;
                searchContent();
            }
            return false;
        };
        mFilterName.setOnEditorActionListener(searchAction);
        view.findViewById(R.id.dl_version_card).setOnClickListener(v -> {
            Context context = requireContext();
            CharSequence[] items = {context.getString(R.string.ui_all_versions), context.getString(R.string.ui_pick_version)};
            M3Dialog.choose(context, "Version", items, mFilterVersion.length() == 0 || "Version".contentEquals(mFilterVersion.getText()) ? 0 : 1, index -> {
                if (index == 0) setVersionFilter("");
                else VersionSelectorDialog.open(requireContext(), true, (id, snapshot) -> setVersionFilter(id));
            });
        });
        view.findViewById(R.id.dl_page_prev).setOnClickListener(v -> {
            if (mPage > 1) {
                mPage--;
                searchContent();
            }
        });
        view.findViewById(R.id.dl_page_next).setOnClickListener(v -> {
            if (mPage < mTotalPages) {
                mPage++;
                searchContent();
            }
        });
        view.findViewById(R.id.dl_platform_card).setOnClickListener(v -> {
            Context context = requireContext();
            CharSequence[] items = {context.getString(R.string.m3_platform_modrinth), context.getString(R.string.m3_platform_curseforge)};
            M3Dialog.choose(context, context.getString(R.string.m3_target_platform), items, mPlatform, index -> {
                mPlatform = index;
                updatePlatform();
                mPage = 1;
                searchContent();
            });
        });
        updatePlatform();
    }

    private void setVersionFilter(String version) {
        mTypedVersion = version;
        mFilterVersion.setText(version.isEmpty() ? "Version" : version);
        mPage = 1;
        searchContent();
    }

    private void updatePlatform() {
        boolean modrinth = mPlatform == ContentApi.PLATFORM_MODRINTH;
        mPlatformValue.setText(modrinth ? R.string.m3_platform_modrinth : R.string.m3_platform_curseforge);
        mPlatformValue.setTextColor(modrinth ? 0xFF1ED91E : 0xFFF4B445);
    }

    private void searchContent() {
        if (!isAdded() || getView() == null) return;
        String key = getString(R.string.curseforge_api_key);
        if (mPlatform == ContentApi.PLATFORM_CURSEFORGE && !ContentApi.hasCurseforgeKey(key)) {
            showContentMessage(getString(R.string.m3_no_cf_key));
            return;
        }
        if (mMode == MODE_SAVES && mPlatform == ContentApi.PLATFORM_MODRINTH) {
            showContentMessage(getString(R.string.m3_saves_curseforge_only));
            return;
        }
        final int generation = ++mGeneration;
        final int platform = mPlatform;
        final String type = type(mMode);
        final String query = mFilterName.getText().toString().trim();
        final String version = mTypedVersion;
        final int sort = 0; // relevansi
        final int page = mPage;
        mItems.clear();
        mContentAdapter.notifyDataSetChanged();
        mContentStatus.setText(R.string.m3_loading);
        mContentStatus.setVisibility(View.VISIBLE);
        MojoApplication.sExecutorService.execute(() -> {
            ContentApi.Page result = ContentApi.search(key, platform, type, query, version, sort, page);
            Tools.runOnUiThread(() -> {
                if (!isAdded() || getView() == null || generation != mGeneration) return;
                if (result == null) {
                    showContentMessage(getString(R.string.m3_load_failed));
                    return;
                }
                mItems.addAll(result.items);
                mContentAnimLeft = ENTRANCE_ROWS;
                mContentAdapter.notifyDataSetChanged();
                mContentList.scrollToPosition(0);
                mTotalPages = (result.total + ContentApi.PAGE_SIZE - 1) / ContentApi.PAGE_SIZE;
                mPageText.setText(mTotalPages == 0 ? getString(R.string.m3_page_empty) : mPage + " / " + mTotalPages);
                mContentStatus.setText(R.string.m3_no_results);
                mContentStatus.setVisibility(mItems.isEmpty() ? View.VISIBLE : View.GONE);
            });
        });
    }

    private void showContentMessage(String message) {
        mGeneration++;
        mItems.clear();
        mContentAdapter.notifyDataSetChanged();
        mTotalPages = 0;
        mPageText.setText(R.string.m3_page_empty);
        mContentStatus.setText(message);
        mContentStatus.setVisibility(View.VISIBLE);
    }

    private static String detectLoader(String versionId) {
        if (versionId == null) return null;
        String lower = versionId.toLowerCase(Locale.ROOT);
        if (lower.contains("neoforge")) return "neoforge";
        if (lower.contains("fabric")) return "fabric";
        if (lower.contains("quilt")) return "quilt";
        if (lower.contains("forge")) return "forge";
        return null;
    }

    private static String detectGameVersion(String versionId) {
        if (versionId == null) return null;
        Object table = ExtraCore.getValue(ExtraConstants.RELEASE_TABLE);
        Matcher matcher = VERSION_TOKEN.matcher(versionId);
        String first = null;
        while (matcher.find()) {
            String token = matcher.group();
            if (first == null) first = token;
            if (table instanceof JVersionList && ((JVersionList) table).versions != null) {
                for (JVersionList.Version version : ((JVersionList) table).versions) {
                    if (token.equals(version.id)) return token;
                }
            }
        }
        return first;
    }

    private static String folderFor(String type) {
        switch (type) {
            case ContentApi.TYPE_RESOURCEPACK:
                return "resourcepacks";
            case ContentApi.TYPE_SHADER:
                return "shaderpacks";
            case ContentApi.TYPE_SAVES:
                return "saves";
            default:
                return "mods";
        }
    }

    /** {versi game, loader} yang dipilih (ketikan pengguna atau instance terpilih). Jalankan di thread latar. */
    private String[] currentTarget() {
        Instance instance = Instances.loadSelectedInstance();
        String instanceVersion = instance == null ? null : detectGameVersion(instance.versionId);
        String instanceLoader = instance == null ? null : detectLoader(instance.versionId);
        String typed = mTypedVersion;
        if (typed != null && !typed.isEmpty()) {
            return new String[]{typed, typed.equals(instanceVersion) ? instanceLoader : null};
        }
        return new String[]{instanceVersion, instanceLoader};
    }

    /** Versi game dan loader untuk mencari dependensi, disesuaikan dengan file yang dipilih. */
    private String[] dependencyTarget(ContentApi.FileVersion file) {
        String[] wanted = currentTarget();
        String gameVersion = wanted[0];
        if (gameVersion == null || gameVersion.isEmpty() || !file.gameVersions.contains(gameVersion)) {
            gameVersion = file.gameVersions.isEmpty() ? null : file.gameVersions.get(file.gameVersions.size() - 1);
        }
        String loader = wanted[1] == null ? null : wanted[1].toLowerCase(Locale.ROOT);
        if (loader == null || !file.loaders.contains(loader)) {
            loader = null;
            for (String candidate : file.loaders) {
                if (candidate.equals("fabric") || candidate.equals("forge") || candidate.equals("quilt")
                        || candidate.equals("neoforge")) {
                    loader = candidate;
                    break;
                }
            }
        }
        return new String[]{gameVersion, loader};
    }

    private static boolean alreadyInstalled(File dir, String fileName) {
        return git.artdeell.mojo.contentbrowser.ModFiles.alreadyInstalled(dir, fileName);
    }

    private void setupVersionPanel(View view) {
        mVersionBackCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                if (mVersionPanel != null) mVersionPanel.hide();
            }
        };
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(), mVersionBackCallback);
        mVersionPanel = new ContentVersionPanel(this, view.findViewById(R.id.panel_versions), new ContentVersionPanel.Host() {
            @Override
            public String[] preferredTarget() {
                return currentTarget();
            }

            @Override
            public void onFilePicked(ContentApi.Item item, ContentApi.FileVersion file) {
                DownloadFragment.this.onFilePicked(item, file);
            }

            @Override
            public void onVisibilityChanged(boolean open) {
                mVersionBackCallback.setEnabled(open);
                requireView().findViewById(R.id.dl_browse).setVisibility(open ? View.GONE : View.VISIBLE);
            }
        });
    }

    // ---- unduhan paralel: tiap unduhan memakai satu slot progres (ProgressLayout.CONTENT_DOWNLOADS)
    private static final java.util.Set<String> sInFlight =
            java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    /** Tugas yang berjalan selain unduhan konten (unduh game, pasang modpack, dll). */
    private static boolean otherTasksRunning() {
        int mine = 0;
        for (String key : ProgressLayout.CONTENT_DOWNLOADS) {
            if (git.artdeell.mojo.progresskeeper.ProgressKeeper.hasProgressKey(key)) mine++;
        }
        return git.artdeell.mojo.progresskeeper.ProgressKeeper.getTaskCount() > mine;
    }

    /** Ambil slot kosong (thread UI) dan langsung tandai terpakai; null kalau semua penuh. */
    private static String claimSlot(String title) {
        for (String key : ProgressLayout.CONTENT_DOWNLOADS) {
            if (!git.artdeell.mojo.progresskeeper.ProgressKeeper.hasProgressKey(key)) {
                ProgressLayout.setProgress(key, 0, R.string.m3_downloading, title);
                return key;
            }
        }
        return null;
    }

    private void onFilePicked(ContentApi.Item item, ContentApi.FileVersion file) {
        Context context = requireContext();
        if (otherTasksRunning()) {
            Toast.makeText(context, R.string.tasks_ongoing, Toast.LENGTH_LONG).show();
            return;
        }
        installContentFile(item, file);
    }

    private void installContentFile(ContentApi.Item item, ContentApi.FileVersion file) {
        Context context = requireContext();
        MojoApplication.sExecutorService.execute(() -> {
            Instance instance = Instances.loadSelectedInstance();
            final File destination = instance == null ? null : new File(instance.getGameDirectory(), folderFor(item.type));
            Tools.runOnUiThread(() -> {
                if (!isAdded()) return;
                if (destination == null) {
                    Toast.makeText(context, R.string.no_instance, Toast.LENGTH_LONG).show();
                    return;
                }
                downloadFile(item, file, destination);
            });
        });
    }

    private void downloadFile(ContentApi.Item item, ContentApi.FileVersion file, File destinationDir) {
        Context context = requireContext();
        if (otherTasksRunning()) {
            Toast.makeText(context, R.string.tasks_ongoing, Toast.LENGTH_LONG).show();
            return;
        }
        final String flightKey = destinationDir.getAbsolutePath() + "|" + item.id;
        if (!sInFlight.add(flightKey)) {
            Toast.makeText(context, R.string.tasks_ongoing, Toast.LENGTH_SHORT).show(); // file ini sedang diunduh
            return;
        }
        final String slot = claimSlot(item.title);
        if (slot == null) {
            sInFlight.remove(flightKey);
            Toast.makeText(context, "Maksimal " + ProgressLayout.CONTENT_DOWNLOADS.length
                    + " unduhan sekaligus, tunggu salah satu selesai", Toast.LENGTH_LONG).show();
            return;
        }
        final String curseforgeKey = context.getString(R.string.curseforge_api_key);
        MojoApplication.sExecutorService.execute(() -> {
            try {
                boolean isWorld = ContentApi.TYPE_SAVES.equals(item.type);
                downloadOne(item, file, destinationDir, isWorld, slot);

                // mod: pasang juga dependensi wajibnya secara otomatis
                int installedDeps = 0;
                List<String> failed = new ArrayList<>();
                if (ContentApi.TYPE_MOD.equals(item.type) && !file.dependencies.isEmpty()) {
                    ProgressLayout.setProgress(slot, 0, R.string.m3_checking_deps, item.title);
                    String[] target = dependencyTarget(file);
                    List<ContentApi.ResolvedDependency> deps;
                    try {
                        deps = ContentApi.resolveDependencies(curseforgeKey, item, file, target[0], target[1]);
                    } catch (RuntimeException e) {
                        deps = Collections.emptyList();
                    }
                    for (ContentApi.ResolvedDependency dep : deps) {
                        String name = dep.file.fileName == null || dep.file.fileName.isEmpty()
                                ? dep.item.id + ".jar" : FileUtils.escapeFileName(dep.file.fileName);
                        if (alreadyInstalled(destinationDir, name)) continue; // sudah terpasang
                        try {
                            downloadOne(dep.item, dep.file, destinationDir, false, slot);
                            installedDeps++;
                        } catch (IOException e) {
                            failed.add(dep.item.title);
                        }
                    }
                }

                final int depCount = installedDeps;
                final List<String> depFailed = failed;
                Tools.runOnUiThread(() -> {
                    StringBuilder message = new StringBuilder(
                            context.getString(R.string.m3_installed_to, folderFor(item.type)));
                    if (depCount > 0) message.append('\n').append(context.getString(R.string.m3_deps_installed, depCount));
                    if (!depFailed.isEmpty()) {
                        message.append('\n').append(context.getString(R.string.m3_deps_failed, android.text.TextUtils.join(", ", depFailed)));
                    }
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show();
                });
            } catch (IOException e) {
                Tools.showErrorRemote(e);
            } finally {
                sInFlight.remove(flightKey);
                ProgressLayout.clearProgress(slot);
            }
        });
    }

    /** Unduh satu file (berjalan di thread latar). Dunia (saves) diekstrak ke folder tujuan. */
    private void downloadOne(ContentApi.Item item, ContentApi.FileVersion file, File destinationDir, boolean isWorld, String slot) throws IOException {
        String fileName = file.fileName == null || file.fileName.isEmpty() ? item.id + ".jar" : file.fileName;
        fileName = FileUtils.escapeFileName(fileName);
        File target = isWorld ? new File(Tools.DIR_CACHE, fileName) : new File(destinationDir, fileName);
        DownloadUtils.downloadFileMonitored(file.url, target, null, (current, max) -> {
            int percent = max > 0 ? (int) ((current * 100L) / max) : 0;
            ProgressLayout.setProgress(slot, percent, R.string.m3_downloading, item.title);
        });
        if (isWorld) {
            try {
                extractZip(target, destinationDir);
            } finally {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
            }
        }
    }

    private static void extractZip(File zip, File destinationDir) throws IOException {
        String rootPath = destinationDir.getCanonicalPath() + File.separator;
        FileUtils.ensureDirectory(destinationDir);
        try (InputStream raw = new FileInputStream(zip); ZipInputStream zis = new ZipInputStream(raw)) {
            ZipEntry entry;
            byte[] buffer = new byte[16384];
            while ((entry = zis.getNextEntry()) != null) {
                File out = new File(destinationDir, entry.getName());
                if (!out.getCanonicalPath().startsWith(rootPath)) throw new IOException("Bad zip entry: " + entry.getName());
                if (entry.isDirectory()) {
                    FileUtils.ensureDirectory(out);
                    continue;
                }
                FileUtils.ensureParentDirectory(out);
                try (OutputStream os = new FileOutputStream(out)) {
                    int read;
                    while ((read = zis.read(buffer)) != -1) os.write(buffer, 0, read);
                }
            }
        }
    }

    private class ContentAdapter extends RecyclerView.Adapter<ContentAdapter.Holder> {
        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_dl_content, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            ContentApi.Item item = mItems.get(position);
            holder.title.setText(item.title);
            holder.desc.setText(item.description);
            ImageLoader.load(holder.icon, item.iconUrl, M3Dialog.dp(holder.icon.getContext(), 80));
            holder.itemView.setOnClickListener(v -> {
                mVersionPanel.open(item);
            });
            Fluid.pressAll(holder.itemView);
            if (mContentAnimLeft > 0) {
                mContentAnimLeft--;
                Fluid.itemIn(holder.itemView, position);
            } else {
                Fluid.settle(holder.itemView);
            }
        }

        @Override
        public int getItemCount() {
            return mItems.size();
        }

        class Holder extends RecyclerView.ViewHolder {
            final ImageView icon;
            final TextView title, desc;

            Holder(@NonNull View itemView) {
                super(itemView);
                icon = itemView.findViewById(R.id.dlc_icon);
                title = itemView.findViewById(R.id.dlc_title);
                desc = itemView.findViewById(R.id.dlc_desc);
            }
        }
    }
}
