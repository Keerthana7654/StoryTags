package in.storytags;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.junit.jupiter.api.Assertions.assertNotNull;

@SpringBootTest(properties = "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration")
class StoryTagsApplicationTest {

    @Test
    void loadsApplication(ApplicationContext context) {
        assertNotNull(context.getBean(StoryTagsApplication.class));
    }
}
