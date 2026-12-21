package com.example;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GuardianContactMigrationTest {
    @Test
    void movesLegacyContactsWithoutChangingCredentialsOrEnablingSms() throws Exception {
        try (var db = DriverManager.getConnection("jdbc:h2:mem:contactMigration;MODE=MySQL;DATABASE_TO_LOWER=TRUE");
             var sql = db.createStatement()) {
            sql.execute("""
                    CREATE TABLE students (id BIGINT PRIMARY KEY, parent_name VARCHAR(50), parent_phone VARCHAR(20),
                        pin VARCHAR(4), pin_hash VARCHAR(100), failed_login_count INT)
                    """);
            sql.execute("""
                    INSERT INTO students VALUES
                        (1, '가', '010-0000-1234', NULL, 'fixture', 3),
                        (2, NULL, NULL, '1234', NULL, 0),
                        (3, '기존', NULL, NULL, NULL, 0),
                        (4, '이름', NULL, NULL, NULL, 0)
                    """);
            migrate(sql, "2026-12-20-02-guardian-contacts.sql");
            sql.execute("UPDATE students SET secondary_parent_name='나', secondary_parent_phone='010-0000-1111' WHERE id=1");
            sql.execute("UPDATE students SET secondary_parent_phone='010-0000-3333' WHERE id=3");
            migrate(sql, "2026-12-21-01-student-guardian-contacts.sql");
            assertCount(sql, "students WHERE id=1 AND pin_hash='fixture' AND failed_login_count=3 AND pin IS NULL", 1);
            assertCount(sql, "students WHERE id=2 AND pin='1234' AND pin_hash IS NULL", 1);
            assertCount(sql, "students WHERE parent_name IS NOT NULL OR parent_phone IS NOT NULL "
                    + "OR secondary_parent_name IS NOT NULL OR secondary_parent_phone IS NOT NULL", 0);
            assertCount(sql, "student_guardian_contacts WHERE sms_enabled", 0);
            assertCount(sql, "student_guardian_contacts WHERE student_id=1 AND primary_guardian AND phone='010-0000-1234'", 1);
            assertCount(sql, "student_guardian_contacts WHERE guardian_name='나' AND phone='010-0000-1111'", 1);
            assertCount(sql, "student_guardian_contacts WHERE student_id=2", 0);
            assertCount(sql, "student_guardian_contacts WHERE student_id=3 AND primary_guardian AND phone='010-0000-3333'", 1);
            assertCount(sql, "student_guardian_contacts WHERE guardian_name='이름' AND phone IS NULL", 1);
            assertThrows(java.sql.SQLException.class, () -> sql.execute(
                    "UPDATE student_guardian_contacts SET primary_guardian=TRUE WHERE student_id=1"));
        }
    }

    private static void migrate(Statement sql, String name) throws Exception {
        String script = Files.readString(Path.of("migrations", name)).replaceAll("(?m)^--.*$", "")
                .replace("START TRANSACTION", "SET AUTOCOMMIT FALSE");
        for (var statement : script.split(";")) if (!statement.isBlank()) sql.execute(statement);
    }

    private static void assertCount(Statement sql, String from, int expected) throws Exception {
        try (var result = sql.executeQuery("SELECT COUNT(*) FROM " + from)) {
            result.next();
            assertThat(result.getInt(1)).isEqualTo(expected);
        }
    }
}
