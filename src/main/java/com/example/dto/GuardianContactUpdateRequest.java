package com.example.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.util.List;

public record GuardianContactUpdateRequest(
        @NotEmpty @Size(max = 500) List<@NotNull @Valid Item> students) {
    // Complete desired list plus explicit deletions. A missing spreadsheet row cannot remove a contact.
    public record Item(
            @NotNull @Positive Long studentId,
            @NotBlank String studentName,
            @NotNull @PositiveOrZero Long version,
            @NotNull List<@NotNull @Valid Contact> contacts,
            @NotNull List<@NotBlank String> removedIds) {}

    public record Contact(
            @Size(max = 36) String id,
            @Size(max = 50) String name,
            @Size(max = 30) String phone,
            @NotNull Boolean primary,
            @NotNull Boolean smsEnabled) {}
}
