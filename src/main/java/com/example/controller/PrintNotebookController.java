package com.example.controller;
import com.example.service.printnotebook.*;
import static com.example.service.printnotebook.PrintTypes.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.http.*;
import java.util.*;
import java.io.IOException;
@RestController @RequestMapping("/api/tests/{testId}/print-notebooks")
@PreAuthorize("hasRole('TEACHER')") @RequiredArgsConstructor
public class PrintNotebookController {
    private final PrintNotebookService service;
    @GetMapping("/pdf/areas") public ResponseEntity<AreaSheet> areas(@PathVariable Long testId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.areas(testId));
    }
    @PutMapping("/pdf/areas") public ResponseEntity<AreaSheet> saveAreas(@PathVariable Long testId,
            @RequestBody AreaUpdate update) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.saveAreas(testId,update));
    }
    @GetMapping("/pdf") public ResponseEntity<PdfPreview> preview(@PathVariable Long testId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.preview(testId));
    }
    @GetMapping("/pdf/{source}/{page}") public ResponseEntity<byte[]> page(@PathVariable Long testId,
            @PathVariable String source,@PathVariable int page) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_PNG)
                .body(service.page(testId,source,page));
    }
    @GetMapping("/materials") public List<Material> materials(@PathVariable Long testId){return service.materials(testId);}
    @GetMapping("/workers") public List<WorkerView> workers(@PathVariable Long testId){return service.workerList(testId);}
    @PostMapping("/workers") public ResponseEntity<Registration> register(@PathVariable Long testId,@RequestBody WorkerRegistration r){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.register(testId,r.name()));}
    @DeleteMapping("/workers/{id}") public void revoke(@PathVariable Long testId,@PathVariable String id){service.revoke(testId,id);}
    @GetMapping public ResponseEntity<List<JobView>> list(@PathVariable Long testId){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.list(testId));}
    @PostMapping public JobView create(@PathVariable Long testId,@RequestBody CreateRequest r){return service.create(testId,r);}
    @GetMapping("/{id}/download") public ResponseEntity<byte[]> download(@PathVariable Long testId,@PathVariable String id)throws IOException{
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType("application/zip")).header("X-Content-Type-Options","nosniff").header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=notebooks.zip").body(service.download(testId,id));
    }
}
