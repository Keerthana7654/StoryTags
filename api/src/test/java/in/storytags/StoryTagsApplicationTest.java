package in.storytags;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;

import static org.junit.jupiter.api.Assertions.assertNotNull;

@SpringBootTest(properties = {
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration",
        "storytags.storage=memory", "storytags.sweep=false"
})
class StoryTagsApplicationTest {

    @MockitoBean private Owners owners;
    @MockitoBean private JdbcTemplate db;
    @MockitoBean private PlatformTransactionManager transactions;

    @Test
    void loadsApplication(ApplicationContext context) {
        assertNotNull(context.getBean(StoryTagsApplication.class));
    }
}
