package com.example.entity;
import jakarta.persistence.*;
import java.time.Instant;
@Entity @Table(name="print_notebook_workers")
public class PrintNotebookWorker {
    @Id @Column(length=36) public String id;
    @Column(nullable=false) public Long academyId;
    @Column(nullable=false) public Long classId;
    @Column(nullable=false) public Long ownerId;
    @Column(nullable=false,length=80) public String name;
    @Column(nullable=false,length=64) public String tokenHash;
    @Column(nullable=false) public boolean revoked;
    @Column(nullable=false) public Instant createdAt;
    public Instant lastSeen;
    @Lob @Column(columnDefinition="LONGTEXT") public String catalog;
}
