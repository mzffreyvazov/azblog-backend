package com.azblog.azblog_backend.web;

import com.azblog.azblog_backend.media.MediaUrlResolver;
import com.azblog.azblog_backend.post.PostService;
import com.azblog.azblog_backend.security.RateLimitProperties;
import com.azblog.azblog_backend.security.SecurityConfig;
import com.azblog.azblog_backend.security.SecurityProperties;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(BookmarkApiController.class)
@Import({SecurityConfig.class, GlobalExceptionHandler.class})
@EnableConfigurationProperties({SecurityProperties.class, RateLimitProperties.class})
class BookmarkApiControllerWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PostService postService;

    @MockitoBean
    private AzDateFormatter azDateFormatter;

    @MockitoBean
    private PlaceholderBannerService placeholderBannerService;

    @MockitoBean
    private MediaUrlResolver mediaUrlResolver;

    @Test
    void batchAllowsAnonymousEmptyPostWithoutCsrf() throws Exception {
        mockMvc.perform(post("/api/posts/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[]}"))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));

        mockMvc.perform(post("/api/posts/batch"))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));

        verifyNoInteractions(postService);
    }

    @Test
    @SuppressWarnings("unchecked")
    void batchAllowsUpTo500IdsAndRejectsOversizedRequestsWith400Json() throws Exception {
        when(postService.getPublicPostsByIds(anyList())).thenReturn(List.of());
        String validIdsJson = LongStream.rangeClosed(1, 500)
                .mapToObj(Long::toString)
                .collect(java.util.stream.Collectors.joining(",", "{\"ids\":[", "]}"));

        mockMvc.perform(post("/api/posts/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validIdsJson))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "SAMEORIGIN"))
                .andExpect(header().string("Content-Security-Policy", containsString("script-src 'self'")))
                .andExpect(header().string("Content-Security-Policy", containsString("object-src 'none'")));

        ArgumentCaptor<List<Long>> captor = ArgumentCaptor.forClass(List.class);
        verify(postService).getPublicPostsByIds(captor.capture());
        assertThat(captor.getValue()).hasSize(500);
        assertThat(captor.getValue().getFirst()).isEqualTo(1L);
        assertThat(captor.getValue().getLast()).isEqualTo(500L);

        String oversizedIdsJson = LongStream.rangeClosed(1, 501)
                .mapToObj(Long::toString)
                .collect(java.util.stream.Collectors.joining(",", "{\"ids\":[", "]}"));
        mockMvc.perform(post("/api/posts/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(oversizedIdsJson))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.ok").value(false))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void apiResourceNotFoundReturnsJson404() throws Exception {
        when(postService.getPublicPostsByIds(anyList()))
                .thenThrow(new ResourceNotFoundException("Post not found: 999"));

        mockMvc.perform(post("/api/posts/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[999]}"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.ok").value(false))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.message").value("Post not found: 999"));
    }

    @Test
    void adminAndActuatorSecurityRulesEnforcedInSlice() throws Exception {
        mockMvc.perform(get("/admin/triage"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/login"));

        mockMvc.perform(get("/admin/triage")
                        .header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/actuator/env"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/login"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void actuatorEnvDeniedEvenForAdmin() throws Exception {
        mockMvc.perform(get("/actuator/env"))
                .andExpect(status().isForbidden());
    }
}
