package com.example.dto;

public record PrintNotebookPurgeImpactDto(
        String revision,
        long jobs,
        long studentCopies,
        long files,
        long sharedJobs,
        long otherStudentCopies) {
}
