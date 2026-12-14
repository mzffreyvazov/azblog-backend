package com.azblog.azblog_backend;

import com.azblog.azblog_backend.link.ExternalLinkCheckService;
import com.azblog.azblog_backend.link.PostLinkRepository;
import com.azblog.azblog_backend.link.PostLinkService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/** Smoke test: every post_links SQL statement executes against the real schema. */
@SpringBootTest
class PostLinkSqlSmokeTest {

    @Autowired
    PostLinkService service;
    @Autowired
    PostLinkRepository repository;
    @Autowired
    ExternalLinkCheckService checker;

    @Test
    void statementsExecute() {
        assertNotNull(service.resolveAll());
        assertNotNull(repository.findLinkViews(1L));
        assertNotNull(repository.findBacklinks(1L, 10));
        assertNotNull(repository.findPendingExternal(5, java.time.Instant.now().minusSeconds(60)));
        assertNotNull(service.rewriterFor(1L));
    }
}
