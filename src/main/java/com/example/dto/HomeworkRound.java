package com.example.dto;

import java.time.LocalDate;
import java.util.List;

public record HomeworkRound(String subject, LocalDate date, List<Part> parts) {
    public record Part(String unit, String middle, String type, int attempted, int skipped, List<String> wrong) {}
}
