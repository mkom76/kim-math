package com.example.service.omr;

import com.example.entity.Academy;
import com.example.entity.AcademyClass;
import com.example.entity.QuestionType;
import com.example.entity.TestQuestion;
import com.example.service.AuthorizationService;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles({"prod", "test"})
@Transactional
class OmrMemoryIntegrationTest {
    @Autowired OmrService service;
    @Autowired EntityManager em;
    @Autowired HikariDataSource dataSource;
    @MockitoBean AuthorizationService authorization;

    @Test void production_context_and_database_can_process_scans_with_the_smaller_heap() throws Exception {
        var academy = Academy.builder().name("메모리 검증 학원").build();
        em.persist(academy);
        var classroom = AcademyClass.builder().name("검증 반").academy(academy).build();
        em.persist(classroom);
        var test = com.example.entity.Test.builder().title("OMR 검증").academy(academy).academyClass(classroom).build();
        em.persist(test);
        em.persist(TestQuestion.builder().test(test).number(1).points(100.0).questionType(QuestionType.OBJECTIVE).build());
        em.flush();

        for (int i = 0; i < 3; i++) {
            var scan = service.scan(test.getId(), OmrServiceTest.scannedPdf());
            assertThat(scan.pages()).hasSize(3).allSatisfy(page -> {
                assertThat(page.recognized()).isTrue();
                assertThat(page.marks().getFirst().answer()).isEqualTo("1");
            });
        }
        assertThat(dataSource.getMinimumIdle()).isEqualTo(2);
        assertThat(dataSource.getMaximumPoolSize()).isEqualTo(10);
    }
}
