package git.artdeell.mojo.downloader;

import android.content.res.AssetManager;
import android.os.Build;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;

/** GitHub Releases redirects from a Sectigo chain to a Let's Encrypt CDN. */
public final class GitHubTls {
    private static AssetManager assets;
    private static SSLSocketFactory factory;

    private GitHubTls() {}

    public static synchronized void init(AssetManager manager) {
        assets = manager;
    }

    public static void configure(HttpURLConnection connection) throws IOException {
        if (Build.VERSION.SDK_INT >= 26 || !(connection instanceof HttpsURLConnection)) return;
        String host = connection.getURL().getHost();
        if ("github.com".equalsIgnoreCase(host) || "release-assets.githubusercontent.com".equalsIgnoreCase(host)
                || "mojolauncher.github.io".equalsIgnoreCase(host)
                || "raw.githubusercontent.com".equalsIgnoreCase(host)) {
            ((HttpsURLConnection) connection).setSSLSocketFactory(socketFactory());
        }
    }

    private static synchronized SSLSocketFactory socketFactory() throws IOException {
        if (factory != null) return factory;
        if (assets == null) throw new IOException("GitHub TLS assets unavailable");
        try {
            KeyStore roots = KeyStore.getInstance(KeyStore.getDefaultType());
            roots.load(null, null);
            CertificateFactory parser = CertificateFactory.getInstance("X.509");
            // USERTrust RSA/ECC from the Mozilla CA bundle and ISRG Root X1.
            for (String name : new String[]{"usertrust.pem", "isrgrootx1.pem"}) {
                try (InputStream in = assets.open(name)) {
                    for (Certificate cert : parser.generateCertificates(in)) {
                        roots.setCertificateEntry("root" + roots.size(), cert);
                    }
                }
            }
            TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trust.init(roots);
            SSLContext tls = SSLContext.getInstance("TLS");
            tls.init(null, trust.getTrustManagers(), null);
            factory = tls.getSocketFactory();
            return factory;
        } catch (GeneralSecurityException e) {
            throw new IOException("Cannot initialize GitHub TLS", e);
        }
    }
}
