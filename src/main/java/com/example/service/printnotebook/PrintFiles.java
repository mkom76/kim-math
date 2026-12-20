package com.example.service.printnotebook;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Value;
import java.nio.file.*;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
@Component
public class PrintFiles {
    public static final int MAX_BYTES=50*1024*1024;
    private final Path root;
    public PrintFiles(@Value("${app.print-notebook.storage-dir:}") String directory) {root=directory.isBlank()?null:Path.of(directory).toAbsolutePath().normalize();}
    public static String hash(byte[] data) {
        try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));}
        catch(Exception e) {throw new IllegalStateException(e);}
    }
    public boolean configured(){return root!=null;}
    public static boolean validKey(String key) {
        return key != null && key.matches("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}\\.zip");
    }
    private Path path(String key) throws IOException {
        if(root==null || !validKey(key))throw new IOException("Invalid artifact key");
        if(Files.isSymbolicLink(root))throw new IOException("Invalid storage directory");
        Path p=root.resolve(key);
        if(Files.isSymbolicLink(p))throw new IOException("Invalid artifact path");
        return p;
    }
    public static void validate(byte[] data,int count) throws IOException {
        if(data.length<4 || data.length>MAX_BYTES || count<1 || count>100)throw new IOException("Invalid archive size");
        Set<String> names=new HashSet<>();long total=0;
        try(ZipInputStream zip=new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry e;
            while((e=zip.getNextEntry())!=null) {
                String n=e.getName();
                if(e.isDirectory() || !n.endsWith(".hwpx") || n.contains("/") || n.contains("\\") || n.contains(":") || !names.add(n) || names.size()>count)throw new IOException("Invalid archive entry");
                byte[] item=zip.readNBytes(MAX_BYTES+1);total+=item.length;
                if(item.length>MAX_BYTES || total>200L*1024*1024)throw new IOException("Expanded archive too large");
                boolean section=false,header=false,mimetype=false;long expanded=0;int entries=0;
                try(ZipInputStream hwpx=new ZipInputStream(new ByteArrayInputStream(item))) {
                    ZipEntry h;
                    while((h=hwpx.getNextEntry())!=null) {
                        if(++entries>2000)throw new IOException("Too many HWPX entries");
                        byte[] buf=new byte[8192];int read;
                        while((read=hwpx.read(buf))!=-1){expanded+=read;if(expanded>100L*1024*1024)throw new IOException("HWPX too large");}
                        section|=h.getName().equals("Contents/section0.xml");header|=h.getName().equals("Contents/header.xml");mimetype|=h.getName().equals("mimetype");
                    }
                }
                if(!section||!header||!mimetype)throw new IOException("Invalid HWPX");
            }
        }
        if(names.size()!=count)throw new IOException("Student file count mismatch");
    }
    public String write(byte[] data)throws IOException {String key=UUID.randomUUID()+".zip";if(root!=null)Files.createDirectories(root);Files.write(path(key),data,StandardOpenOption.CREATE_NEW);return key;}
    public byte[] read(String key)throws IOException {Path p=path(key);if(Files.size(p)>MAX_BYTES)throw new IOException("Artifact too large");return Files.readAllBytes(p);}
    public void delete(String key)throws IOException {
        if(key==null)return;
        if(root==null || !Files.isDirectory(root))throw new IOException("Storage directory unavailable");
        Files.deleteIfExists(path(key));
    }
}
