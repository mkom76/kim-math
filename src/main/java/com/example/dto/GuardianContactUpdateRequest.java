package com.example.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.util.List;

public record GuardianContactUpdateRequest(
        @NotEmpty @Size(max = 500) List<@NotNull @Valid Item> students) {
    // Omitted values are preserved. Only an explicit empty string clears a field.
    public record Item(
            @NotNull @Positive Long studentId,
            @NotBlank String studentName,
            @NotNull @PositiveOrZero Long version,
            @Size(max = 50) String parentName,
            @Size(max = 30) String parentPhone,
            @Size(max = 50) String secondaryParentName,
            @Size(max = 30) String secondaryParentPhone) {}
}
