package git.artdeell.mojo.value;

import androidx.annotation.Keep;

import git.artdeell.mojo.utils.maven.MavenName;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

@Keep
public class DependentLibrary {
    public MoJsonRule[] rules;
    public MavenName name;
    public LibraryDownloads downloads;
    public String url;
    // sha1/size di level library (tanpa blok downloads.artifact), dipakai profil
    // Fabric/Quilt. Tanpa ini file stale/kosong tidak pernah terdeteksi.
    public String sha1;
    public long size = -1;
    public transient boolean replaced = false;
    public Map<String, String> natives;
    public ExtractSettings extract;

    @Keep
	public static class LibraryDownloads {
		public LibraryArtifact artifact;
        public LibraryClassifierMap classifiers;
		public LibraryDownloads(LibraryArtifact artifact) {
			this.artifact = artifact;
		}
	}

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof DependentLibrary)) return false;
        DependentLibrary that = (DependentLibrary) o;
        return Objects.equals(name, that.name);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(name);
    }

    public static class LibraryClassifierMap extends HashMap<String, LibraryArtifact> {}
}

