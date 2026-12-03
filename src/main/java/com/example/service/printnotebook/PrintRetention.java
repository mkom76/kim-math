package com.example.service.printnotebook;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.*;
import lombok.RequiredArgsConstructor;
@Configuration @EnableScheduling @RequiredArgsConstructor
public class PrintRetention {
    private final PrintNotebookService service;
    @Scheduled(fixedDelayString="${app.print-notebook.cleanup-ms:3600000}")
    public void expire()throws java.io.IOException{service.expire();}
}
