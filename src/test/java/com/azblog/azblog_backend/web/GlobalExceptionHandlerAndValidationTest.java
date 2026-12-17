package com.azblog.azblog_backend.web;

import com.azblog.azblog_backend.blog.HostingProperties;
import com.azblog.azblog_backend.ingestion.IngestionProperties;
import com.azblog.azblog_backend.media.MediaProperties;
import com.azblog.azblog_backend.security.RateLimitProperties;
import com.azblog.azblog_backend.security.SecurityProperties;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.ModelAndView;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerAndValidationTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();
    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    @SuppressWarnings("unchecked")
    void resourceNotFoundReturns404HtmlForBrowsersAnd404JsonForAjaxOrApi() {
        MockHttpServletRequest browserReq = new MockHttpServletRequest("GET", "/posts/999");
        browserReq.addHeader("Accept", "text/html");
        Object browserResult = handler.handleNotFound(new ResourceNotFoundException("Post not found: 999"), browserReq);
        assertThat(browserResult).isInstanceOf(ModelAndView.class);
        ModelAndView mav = (ModelAndView) browserResult;
        assertThat(mav.getViewName()).isEqualTo("error/404");
        assertThat(mav.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);

        MockHttpServletRequest ajaxReq = new MockHttpServletRequest("POST", "/admin/triage/999/publish");
        ajaxReq.addHeader("X-Requested-With", "XMLHttpRequest");
        Object ajaxResult = handler.handleNotFound(new ResourceNotFoundException("Post not found: 999"), ajaxReq);
        assertThat(ajaxResult).isInstanceOf(ResponseEntity.class);
        ResponseEntity<Map<String, Object>> resp = (ResponseEntity<Map<String, Object>>) ajaxResult;
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(resp.getBody()).containsEntry("ok", false).containsEntry("status", 404);
    }

    @Test
    @SuppressWarnings("unchecked")
    void badRequestReturns400HtmlForBrowsersAnd400JsonForApi() {
        MockHttpServletRequest browserReq = new MockHttpServletRequest("GET", "/");
        browserReq.addHeader("Accept", "text/html");
        Object browserResult = handler.handleBadRequest(new IllegalArgumentException("Bad input"), browserReq);
        assertThat(browserResult).isInstanceOf(ModelAndView.class);
        ModelAndView mav = (ModelAndView) browserResult;
        assertThat(mav.getViewName()).isEqualTo("error/error");
        assertThat(mav.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(mav.getModel()).containsEntry("status", 400);

        MockHttpServletRequest apiReq = new MockHttpServletRequest("POST", "/api/posts/batch");
        Object apiResult = handler.handleBadRequest(new IllegalArgumentException("Bad input"), apiReq);
        assertThat(apiResult).isInstanceOf(ResponseEntity.class);
        ResponseEntity<Map<String, Object>> resp = (ResponseEntity<Map<String, Object>>) apiResult;
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(resp.getBody()).containsEntry("ok", false).containsEntry("status", 400);
    }

    @Test
    void configurationPropertiesEnforceBeanValidationConstraints() {
        HostingProperties validHosting = HostingProperties.defaults();
        IngestionProperties validIngestion = new IngestionProperties();
        MediaProperties validMedia = new MediaProperties();
        RateLimitProperties validRateLimit = RateLimitProperties.defaults();
        SecurityProperties validSecurity = SecurityProperties.defaults();

        assertThat(validator.validate(validHosting)).isEmpty();
        assertThat(validator.validate(validIngestion)).isEmpty();
        assertThat(validator.validate(validMedia)).isEmpty();
        assertThat(validator.validate(validRateLimit)).isEmpty();
        assertThat(validator.validate(validSecurity)).isEmpty();

        IngestionProperties badIngestion = new IngestionProperties();
        badIngestion.setMaxPostsPerRun(0);
        badIngestion.setHttpTimeoutSeconds(500);
        assertThat(validator.validate(badIngestion)).hasSize(2);

        HostingProperties badHosting = new HostingProperties(null, "");
        assertThat(validator.validate(badHosting)).isNotEmpty();

        RateLimitProperties badRateLimit = new RateLimitProperties(true, 0, 0, 150, 300, 10);
        assertThat(validator.validate(badRateLimit)).hasSize(3);

        SecurityProperties badSecurity = new SecurityProperties("admin", "   ", false);
        assertThat(validator.validate(badSecurity)).isNotEmpty();

        BookmarkApiController.BatchRequest oversized = new BookmarkApiController.BatchRequest(
                java.util.stream.LongStream.rangeClosed(1, 501).boxed().toList());
        assertThat(validator.validate(oversized)).isNotEmpty();
    }
}
