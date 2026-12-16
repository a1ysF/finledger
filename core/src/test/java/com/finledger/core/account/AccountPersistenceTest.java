package com.finledger.core.account;

import static org.assertj.core.api.Assertions.assertThat;

import com.finledger.core.TestcontainersConfiguration;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;

/**
 * How many SQL statements it costs to store a new Account.
 * Same annotations as AccountApiTest on purpose: Spring then reuses the same
 * context and Postgres container (context caching) instead of starting another.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AccountPersistenceTest {

    @Autowired
    AccountService accountService;

    @Autowired
    EntityManagerFactory entityManagerFactory;

    Statistics statistics;

    @BeforeEach
    void startCounting() {
        // Hibernate's own counter (a USE feature). Switched on here, at runtime,
        // rather than by a test-only property, which would force a new context.
        statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
    }

    @Test
    void openingAnAccountIsASingleInsert() {
        accountService.openCustomerAccount("Nurul Huda");

        // Expected: just the INSERT. A SELECT first would mean save() couldn't tell
        // the Account is new (its UUID is set in Java) and checked the database.
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
    }
}
