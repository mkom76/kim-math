package com.example.service.printnotebook;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PrintFilesDeletionTest {
    @TempDir Path directory;

    @Test
    void deletes_only_the_registered_file_and_treats_an_already_absent_file_as_success() throws IOException {
        var files = new PrintFiles(directory.toString());
        String target = files.write(new byte[]{1});
        String other = files.write(new byte[]{2});
        files.delete(target);
        files.delete(target);
        assertThat(directory.resolve(target)).doesNotExist();
        assertThat(Files.readAllBytes(directory.resolve(other))).containsExactly(2);
    }

    @Test
    void missing_storage_is_not_silently_created_or_reported_as_erased() {
        Path unavailable = directory.resolve("unmounted-volume");
        var files = new PrintFiles(unavailable.toString());
        assertThatThrownBy(() -> files.delete(key())).isInstanceOf(IOException.class);
        assertThat(unavailable).doesNotExist();
        assertThatThrownBy(() -> new PrintFiles("").delete(key())).isInstanceOf(IOException.class);
    }

    @Test
    void rejects_a_noncanonical_key_without_touching_the_file() throws IOException {
        Path retained = Files.write(directory.resolve("retained.zip"), new byte[]{3});
        var files = new PrintFiles(directory.toString());
        for (String invalid : new String[]{"retained.zip", "../retained.zip", key() + "/", "", "A".repeat(36) + ".zip"}) {
            assertThatThrownBy(() -> files.delete(invalid)).isInstanceOf(IOException.class);
        }
        assertThat(Files.readAllBytes(retained)).containsExactly(3);
    }

    @Test
    void refuses_a_symbolic_link_artifact_instead_of_deleting_the_link_or_destination() throws IOException {
        Path retained = Files.write(directory.resolve("retained"), new byte[]{4});
        String key = key();
        Path link = Files.createSymbolicLink(directory.resolve(key), retained);
        assertThatThrownBy(() -> new PrintFiles(directory.toString()).delete(key)).isInstanceOf(IOException.class);
        assertThat(Files.isSymbolicLink(link)).isTrue();
        assertThat(Files.readAllBytes(retained)).containsExactly(4);
    }

    @Test
    void refuses_a_symbolic_link_storage_directory() throws IOException {
        Path actual = Files.createDirectory(directory.resolve("actual"));
        String key = key();
        Path retained = Files.write(actual.resolve(key), new byte[]{5});
        Path link = Files.createSymbolicLink(directory.resolve("linked-root"), actual);
        assertThatThrownBy(() -> new PrintFiles(link.toString()).delete(key)).isInstanceOf(IOException.class);
        assertThat(Files.readAllBytes(retained)).containsExactly(5);
    }

    private String key() { return UUID.randomUUID() + ".zip"; }
}
