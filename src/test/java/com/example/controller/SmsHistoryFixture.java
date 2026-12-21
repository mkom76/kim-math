package com.example.controller;

import com.example.entity.SmsBatch;
import com.example.entity.SmsRecipient;
import com.example.entity.Student;
import com.example.entity.TeacherSmsAccount;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import java.util.UUID;

final class SmsHistoryFixture {
    static SmsRecipient record(EntityManager em, Long teacherId, Long academyId, Student student) {
        var account = new TeacherSmsAccount();
        account.setTeacherId(teacherId);
        account.setRevision(UUID.randomUUID().toString());
        em.persist(account);
        var batch = new SmsBatch();
        batch.setTeacherId(teacherId);
        batch.setAcademyId(academyId);
        batch.setAccountId(account.getId());
        batch.setAccountRevision(account.getRevision());
        batch.setRequestId(UUID.randomUUID().toString());
        batch.setRequestHash("test");
        batch.setPurpose("GENERAL");
        batch.setStatus("TESTED");
        batch.setTestMode(true);
        batch.setMessageType("SMS");
        batch.setSender("0212345678");
        batch.setCreatedAt(LocalDateTime.now());
        var recipient = new SmsRecipient();
        recipient.setBatch(batch);
        recipient.setStudentId(student.getId());
        recipient.setStudentName(student.getName());
        recipient.setPhone("01000008888");
        recipient.setText("일반 안내");
        batch.getRecipients().add(recipient);
        em.persist(batch);
        return recipient;
    }
}
