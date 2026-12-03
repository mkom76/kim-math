package com.example;
import com.example.entity.PrintNotebookJob;
import com.example.entity.PrintNotebookWorker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;
import java.sql.*;
import java.nio.file.*;
import java.util.*;

/** Explicitly opt-in, disposable local DB only. Does not run in the ordinary H2 suite. */
@EnabledIfEnvironmentVariable(named="PRINT_TEST_MYSQL_URL",matches="jdbc:mysql://127\\.0\\.0\\.1:13306/kim_math_print_check_[a-z0-9_]+\\?.*")
class PrintNotebookMySqlTest {
    @Test void manualMigrationMatchesEntitiesAndFencesConcurrentClaims()throws Exception{
        String url=System.getenv("PRINT_TEST_MYSQL_URL"),user=System.getenv("PRINT_TEST_MYSQL_USER"),password=System.getenv("PRINT_TEST_MYSQL_PASSWORD");
        try(var db=DriverManager.getConnection(url,user,password);var stmt=db.createStatement()){
            try(var rs=stmt.executeQuery("SELECT @@port, @@datadir")){assertTrue(rs.next());assertEquals(13306,rs.getInt(1));assertTrue(rs.getString(2).replace('\\','/').contains("kim-math-local/mysql-data"));}
            String sql=Files.readString(Path.of("migrations/20261203_print_notebook_jobs.sql")).replaceAll("(?m)^--.*$","");
            for(String part:sql.split(";"))if(!part.isBlank())stmt.execute(part);
        }
        var config=new org.hibernate.cfg.Configuration().addAnnotatedClass(PrintNotebookJob.class).addAnnotatedClass(PrintNotebookWorker.class);
        config.setProperty("hibernate.connection.url",url);config.setProperty("hibernate.connection.username",user);config.setProperty("hibernate.connection.password",password);
        config.setProperty("hibernate.hbm2ddl.auto","validate");config.setProperty("hibernate.physical_naming_strategy","org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy");
        try(var factory=config.buildSessionFactory()){assertTrue(factory.isOpen());}
        String id=UUID.randomUUID().toString();
        try(var first=DriverManager.getConnection(url,user,password);var second=DriverManager.getConnection(url,user,password)){
            try(var insert=first.prepareStatement("INSERT INTO print_notebook_jobs(id,academy_id,class_id,test_id,requested_by,request_key,status,payload,payload_hash,attempts,created_at,expires_at) VALUES (?,1,1,1,1,?,'QUEUED','{}',?,0,NOW(6),DATE_ADD(NOW(6),INTERVAL 30 DAY))")){
                insert.setString(1,id);insert.setString(2,UUID.randomUUID().toString());insert.setString(3,"a".repeat(64));assertEquals(1,insert.executeUpdate());
            }
            first.setAutoCommit(false);second.setAutoCommit(false);
            try(var lock=first.prepareStatement("SELECT status FROM print_notebook_jobs WHERE id=? FOR UPDATE")){lock.setString(1,id);try(var rows=lock.executeQuery()){assertTrue(rows.next());}}
            try(var conflict=second.prepareStatement("SELECT status FROM print_notebook_jobs WHERE id=? FOR UPDATE NOWAIT")){
                conflict.setString(1,id);SQLException failure=assertThrows(SQLException.class,conflict::executeQuery);assertEquals(3572,failure.getErrorCode());
            }
            first.rollback();second.rollback();
            try(var update=second.prepareStatement("UPDATE print_notebook_jobs SET status='RUNNING',lease_token=?,lease_until=DATE_ADD(NOW(6),INTERVAL 180 SECOND) WHERE id=? AND status='QUEUED'")){
                update.setString(1,UUID.randomUUID().toString());update.setString(2,id);assertEquals(1,update.executeUpdate());assertEquals(0,update.executeUpdate());second.commit();
            }
        }
    }
}
