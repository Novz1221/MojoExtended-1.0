package git.artdeell.mojo.tasks;

import static git.artdeell.mojo.MojoApplication.sExecutorService;

import androidx.annotation.Nullable;

import git.artdeell.mojo.JVersionList;
import git.artdeell.mojo.Tools;
import git.artdeell.mojo.prefs.LauncherPreferences;
import git.artdeell.mojo.utils.DownloadUtils;
import git.artdeell.mojo.utils.RustCore;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/** Class getting the version list, and that's all really */
public class AsyncVersionList {
    private static final int MAX_RETRIES = 5;

    private static JVersionList parseList(String input) throws DownloadUtils.ParseException{
        // Tahap 1: Rust yang membaca daftar versi. Field lengkap versi tetap dibaca ulang
        // dari file JSON saat download, jadi objek ringkas di sini aman untuk UI + unduhan.
        String[] nativeList = RustCore.versionList(input);
        if (nativeList != null && nativeList.length >= 2) {
            JVersionList list = new JVersionList();
            list.latest = new HashMap<>();
            list.latest.put("release", nativeList[0]);
            list.latest.put("snapshot", nativeList[1]);
            List<JVersionList.Version> versions = new ArrayList<>();
            for (int i = 2; i + 6 < nativeList.length && !"END".equals(nativeList[i]); i += 7) {
                JVersionList.Version version = new JVersionList.Version();
                version.id = nativeList[i];
                version.type = nativeList[i + 1];
                version.time = nativeList[i + 2];
                version.releaseTime = nativeList[i + 3];
                version.sha1 = nativeList[i + 4];
                version.url = nativeList[i + 5];
                try {
                    version.size = Long.parseLong(nativeList[i + 6]);
                } catch (NumberFormatException ignored) {
                    version.size = 0;
                }
                versions.add(version);
            }
            if (!versions.isEmpty()) {
                list.versions = versions.toArray(new JVersionList.Version[0]);
                return list;
            }
        }
        try {
            return Tools.GLOBAL_GSON.fromJson(input, JVersionList.class);
        }catch (Exception e) {
            throw new DownloadUtils.ParseException(e);
        }
    }

    private void getVersionListAsync(VersionDoneListener versionDoneListener, int retries) {
        try {
            JVersionList versionList = DownloadUtils.downloadStringCached(
                    LauncherPreferences.PREF_VERSION_REPOS,
                    "version_list",
                    AsyncVersionList::parseList
            );
            if(versionDoneListener != null) versionDoneListener.onVersionDone(versionList);
        }catch (IOException | DownloadUtils.ParseException e) {
            if(retries < MAX_RETRIES) {
                getVersionListAsync(versionDoneListener, retries + 1);
            } else {
                versionDoneListener.onVersionDone(null);
                Tools.showErrorRemote(e);
            }
        }
    }

    public void getVersionList(@Nullable VersionDoneListener listener) {
        sExecutorService.execute(() -> getVersionListAsync(listener, 0));
    }

    /** Basic listener, acting as a callback */
    public interface VersionDoneListener{
        void onVersionDone(JVersionList versions);
    }

}
