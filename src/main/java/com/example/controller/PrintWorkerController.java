package com.example.controller;
import com.example.service.printnotebook.*;
import static com.example.service.printnotebook.PrintTypes.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.*;
import org.springframework.web.server.ResponseStatusException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import java.io.IOException;
@RestController @RequestMapping("/api/print-worker") @RequiredArgsConstructor
public class PrintWorkerController {
    private final PrintNotebookService service;
    private String token(String value){if(value==null||!value.startsWith("Bearer "))throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);return value.substring(7);}
    @PostMapping("/catalog") public void catalog(@RequestHeader("Authorization") String a,@RequestBody List<Material> m){service.advertise(token(a),m);}
    @PostMapping("/claim") public ResponseEntity<Claim> claim(@RequestHeader("Authorization") String a,@RequestHeader(value="X-Notebook-Pdf",defaultValue="0") String pdf){Claim c=service.claim(token(a),"2".equals(pdf));return c==null?ResponseEntity.noContent().build():ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(c);}
    @PostMapping("/{id}/images/{student}/{number}")
    public ResponseEntity<NotebookPdf.Images> images(@RequestHeader("Authorization") String a,
            @PathVariable String id,@RequestHeader("X-Lease-Token") String lease,
            @PathVariable int student,@PathVariable int number) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.images(token(a),id,lease,student,number));
    }
    @PostMapping("/{id}/heartbeat") public void heartbeat(@RequestHeader("Authorization") String a,@PathVariable String id,@RequestHeader("X-Lease-Token") String lease){service.heartbeat(token(a),id,lease);}
    @PostMapping("/{id}/fail") public void fail(@RequestHeader("Authorization") String a,@PathVariable String id,@RequestHeader("X-Lease-Token") String lease,@RequestBody Map<String,String> body){service.fail(token(a),id,lease,body.getOrDefault("code","BUILD_FAILED"));}
    @PutMapping(value="/{id}/artifact",consumes="application/zip") public void upload(@RequestHeader("Authorization") String a,@PathVariable String id,@RequestHeader("X-Lease-Token") String lease,@RequestHeader("X-Content-SHA256") String hash,HttpServletRequest request)throws IOException{
        if(request.getContentLengthLong()>PrintFiles.MAX_BYTES)throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        byte[] data=request.getInputStream().readNBytes(PrintFiles.MAX_BYTES+1);
        if(data.length>PrintFiles.MAX_BYTES)throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        service.upload(token(a),id,lease,data,hash);
    }
}
