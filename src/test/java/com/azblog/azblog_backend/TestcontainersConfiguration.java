package com.azblog.azblog_backend;

import com.azblog.azblog_backend.author.AuthorRepository;
import com.azblog.azblog_backend.blog.BlogRepository;
import com.azblog.azblog_backend.post.ArchivedBodyRepository;
import com.azblog.azblog_backend.post.PostRepository;
import com.azblog.azblog_backend.topic.TopicService;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"))
            .withDatabaseName("azblog_test")
            .withUsername("azblog")
            .withPassword("azblog");

    static {
        POSTGRES.start();
    }

    @Bean(destroyMethod = "")
    @ServiceConnection
    PostgreSQLContainer postgresContainer() {
        return POSTGRES;
    }

    @Bean
    IntegrationTestFixtures integrationTestFixtures(JdbcTemplate jdbcTemplate,
                                                    BlogRepository blogRepository,
                                                    AuthorRepository authorRepository,
                                                    PostRepository postRepository,
                                                    ArchivedBodyRepository archivedBodyRepository,
                                                    TopicService topicService,
                                                    CacheManager cacheManager) {
        return new IntegrationTestFixtures(
                jdbcTemplate,
                blogRepository,
                authorRepository,
                postRepository,
                archivedBodyRepository,
                topicService,
                cacheManager
        );
    }
}
