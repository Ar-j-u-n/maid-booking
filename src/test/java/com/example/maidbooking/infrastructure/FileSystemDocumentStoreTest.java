package com.example.maidbooking.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.maidbooking.infrastructure.documents.FileSystemDocumentStore;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Documents are files named by the store; a key can never reach outside its folder. */
class FileSystemDocumentStoreTest {

    @TempDir
    Path root;

    @Test
    void keepsReadsAndDeletesUnderARandomName() {
        FileSystemDocumentStore store = new FileSystemDocumentStore(root.resolve("docs"));
        String key = store.put(new byte[] {1, 2, 3});
        String other = store.put(new byte[] {1, 2, 3});

        assertThat(key).matches("[0-9a-f]{32}").isNotEqualTo(other);
        assertThat(store.get(key)).hasValueSatisfying(bytes -> assertThat(bytes).containsExactly(1, 2, 3));
        store.delete(key);
        assertThat(store.get(key)).isEmpty();
        store.delete(key); // twice is fine
    }

    @Test
    void aKeyThatIsntOneOfItsOwnNamesReadsNothing() throws Exception {
        Path docs = root.resolve("docs");
        FileSystemDocumentStore store = new FileSystemDocumentStore(docs);
        Files.writeString(root.resolve("secret.txt"), "not yours");

        assertThat(store.get("../secret.txt")).isEmpty();
        assertThat(store.get("..%2Fsecret.txt")).isEmpty();
        assertThat(store.get("/etc/passwd")).isEmpty();
        assertThat(store.get("0123456789abcdef0123456789ABCDEF")).isEmpty();
        assertThat(store.get(null)).isEmpty();
        store.delete("../secret.txt");
        assertThat(root.resolve("secret.txt")).exists();
    }
}
