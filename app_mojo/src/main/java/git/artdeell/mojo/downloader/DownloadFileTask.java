package git.artdeell.mojo.downloader;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import androidx.annotation.Keep;
import git.artdeell.mojo.prefs.LauncherPreferences;
import git.artdeell.mojo.utils.RustCore;

import git.artdeell.mojo.utils.HashUtils;

public class DownloadFileTask extends DownloaderTask implements BytesCopiedListener {
    private long mBytesDownloaded = 0;
    private final File mPartFile;
    DownloadFileTask(TaskMetadata mMetadata, Downloader mHostDownloader) {
        super(mMetadata, mHostDownloader);
        String name = partFileName();
        mPartFile = new File(Downloader.sPartFileDir, name);
    }

    @Override
    protected void performTask() throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
        try (InputStream local = Downloader.bundledLibrary(mMetadata.url)) {
            if (local != null) {
                git.artdeell.mojo.utils.FileUtils.ensureParentDirectory(mPartFile);
                git.artdeell.mojo.utils.FileUtils.ensureParentDirectory(mMetadata.path);
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(mPartFile)) {
                    byte[] buffer = new byte[32768];
                    for (int n; (n = local.read(buffer)) != -1;) {
                        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                        out.write(buffer, 0, n);
                    }
                }
                if (mMetadata.sha1Hash != null && !HashUtils.compareSHA1(mPartFile, mMetadata.sha1Hash)) {
                    mPartFile.delete();
                    throw new VerificationException("Bundled library mismatch: " + mMetadata.path);
                }
                movePartFile();
                mDownloader.addSize(mMetadata.path.length());
                mDownloader.submitFileForRecheck(mMetadata);
                return;
            }
        }
        int status;
        try {
            status = RustCore.download(mPartFile, mMetadata.path, mMetadata.size,
                    LauncherPreferences.PREF_VERIFY_FILES ? mMetadata.sha1Hash : null, this);
        } finally {
            disconnect();
        }
        if (status == 0) {
            if (mMetadata.size >= 0) mDownloader.addSize(mMetadata.size - mBytesDownloaded);
            mDownloader.fileComplete();
            return;
        }
        if (status == -2) throw new InterruptedIOException();
        if (status == -1 && networkError != null) throw networkError;
        if (status == -5) throw new VerificationException("Failed to verify " + mMetadata.path);
        if (status < 0) throw new IOException("Failed to download " + mMetadata.path + " (" + status + ")");
        tryDownload(0, true);
        movePartFile();
        mDownloader.submitFileForRecheck(mMetadata);
    }

    private HttpURLConnection connection;
    private InputStream stream;
    private IOException networkError;

    private void disconnect() {
        if (stream != null) {
            try { stream.close(); } catch (IOException ignored) {}
            stream = null;
        }
        if (connection != null) connection.disconnect();
        connection = null;
    }

    // Callback sinkron dari transfer.rs. -1 membaca data, offset lain memulai permintaan.
    @Keep
    private int exchange(long offset, byte[] chunk) {
        if (Thread.currentThread().isInterrupted()) return -2;
        try {
            if (offset >= 0) {
                disconnect();
                mDownloader.addSize(offset - mBytesDownloaded);
                mBytesDownloaded = offset;
                connection = Downloader.openConnection(mMetadata.url);
                connection.setConnectTimeout(10000);
                connection.setRequestProperty("Accept-Encoding", "identity");
                if (offset > 0) connection.setRequestProperty("Range", "bytes=" + offset + "-");
                int code = connection.getResponseCode();
                if (offset > 0) {
                    String range = connection.getHeaderField("Content-Range");
                    if (code != 206 || range == null || !range.startsWith("bytes " + offset + "-")) return -3;
                } else if (code != 200) throw new IOException("HTTP " + code + " for " + mMetadata.path);
                stream = connection.getInputStream();
                return 0;
            }
            int count = stream.read(chunk);
            if (count < 0) return 0;
            onBytesCopied(count);
            mDownloader.recordTraffic(count);
            return count;
        } catch (IOException e) {
            networkError = new IOException("Download failed for " + mMetadata.path, e);
            return Thread.currentThread().isInterrupted() ? -2 : -1;
        }
    }

    private void performRetry(int attempt, boolean rangeAllowed) throws IOException{
        mDownloader.addSize(-mBytesDownloaded); // It will get readded again on next tryDownload() if range is allowed
        tryDownload(attempt + 1, rangeAllowed);
    }

    private String partFileName() {
        String path = mMetadata.path.getPath();
        String longHashBase = new StringBuilder(55 + path.length())
                .append(mMetadata.sha1Hash)
                .append(Long.toHexString(mMetadata.size))
                .append(path)
                .toString();
        String longHash = HashUtils.longHash(longHashBase);
        return new StringBuilder(33)
                .append(longHash)
                .append(".part")
                .toString();
    }

    private void movePartFile() throws IOException {
        File original = mMetadata.path;
        if(original.exists() && !original.delete())
            throw new IOException("Failed to delete original file");
        if(!mPartFile.renameTo(mMetadata.path))
            throw new IOException("Failed to move downloaded partfile");
    }

    private void tryDownload(int attempt, boolean rangeAllowed) throws IOException {
        try {
            if(!mPartFile.exists() || !rangeAllowed) {
                mBytesDownloaded = 0;
                mDownloader.downloadFile(mPartFile, mMetadata.url, this);
            } else {
                long alreadyDownloaded = mPartFile.length();
                mBytesDownloaded = alreadyDownloaded;
                mDownloader.addSize(alreadyDownloaded);
                if(mMetadata.size != -1 && alreadyDownloaded == mMetadata.size) return;
                rangeAllowed = mDownloader.tryContinueDownload(mPartFile, mMetadata.size, mMetadata.url, this);
                if(!rangeAllowed) performRetry(attempt, false);
            }
        }catch (InterruptedIOException e) {
            throw e;
        } catch (IOException e) {
            if(attempt == 5) throw e;
            performRetry(attempt, rangeAllowed);
        }
    }

    @Override
    public void onBytesCopied(int nbytes) {
        mBytesDownloaded += nbytes;
        mDownloader.addSize(nbytes);
    }
}
