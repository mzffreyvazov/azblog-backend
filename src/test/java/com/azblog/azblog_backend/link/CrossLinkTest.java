package com.azblog.azblog_backend.link;

import com.azblog.azblog_backend.link.PostLinkRepository.LinkView;
import com.azblog.azblog_backend.post.LinkRewrite;
import com.azblog.azblog_backend.post.MarkdownRendererService;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CrossLinkTest {

    private final MarkdownRendererService renderer = new MarkdownRendererService();

    private PostLinkService service() {
        return new PostLinkService(null, null, renderer);
    }

    @Test
    void linkKeyUnwrapsWaybackAndNormalizes() {
        String a = PostLinkService.linkKey("https://web.archive.org/web/20120101000000/http://www.Example.blogspot.az/2011/05/post.html#c1");
        String b = PostLinkService.linkKey("https://example.blogspot.com/2011/05/post.html/");
        assertEquals(a, b);
    }

    @Test
    void resolvesInternalPostBlogAndExternalAndSkipsSelf() {
        PostLinkService.LinkIndex index = new PostLinkService.LinkIndex();
        index.addPost(10, "https://a.blogspot.com/2010/01/x.html", null);
        index.addPost(11, "https://b.example/essay", "https://web.archive.org/web/2012/http://old.example/essay");
        index.addBlog(5, "https://a.blogspot.com/");

        String md = """
                [one](http://a.blogspot.co.uk/2010/01/x.html)
                [two](https://web.archive.org/web/2013/http://old.example/essay)
                [home](https://a.blogspot.com)
                [ext](https://dead.example/gone)
                [self](https://b.example/essay)
                [mail](mailto:x@y.z)
                [dup](https://dead.example/gone#frag)
                """;
        List<PostLinkRepository.ResolvedLink> links = service().resolveBody(11, md, index);

        // "two" and "self" both point at post 11 itself and are dropped; "dup" collapses into "ext"
        assertEquals(3, links.size());
        assertEquals(10L, links.get(0).targetPostId());
        assertNull(links.get(1).targetPostId());
        assertEquals(5L, links.get(1).targetBlogId());
        assertNull(links.get(2).targetPostId());
        assertNull(links.get(2).targetBlogId());
    }

    @Test
    void rewriteRules() {
        LinkRewrite internal = rewrite(new LinkView("k", "http://x", 7L, true, null, "INTERNAL", null));
        assertEquals("/posts/7", internal.href());
        assertTrue(internal.internal());

        assertNull(rewrite(new LinkView("k", "http://x", 7L, false, null, "INTERNAL", null)));

        LinkRewrite blog = rewrite(new LinkView("k", "http://x", null, false, "bri", "INTERNAL", null));
        assertEquals("/?source=bri", blog.href());

        LinkRewrite blogTag = rewrite(new LinkView("alinovruzov.com/tag/gunel-movlud",
                "http://alinovruzov.com/tag/gunel-movlud/", null, false, "eli-novruzov", "INTERNAL", null));
        assertEquals("/?source=eli-novruzov&q=gunel+movlud", blogTag.href());
        assertTrue(blogTag.internal());

        LinkRewrite wb = rewrite(new LinkView("k", "http://dead", null, false, null, "WAYBACK_RESCUED",
                "https://web.archive.org/web/2012/http://dead"));
        assertEquals("https://web.archive.org/web/2012/http://dead", wb.href());
        assertFalse(wb.internal());
        assertTrue(wb.title().contains("Wayback"));

        assertNull(rewrite(new LinkView("k", "http://live", null, false, null, "LIVE", null)));
    }

    @Test
    void rendererAppliesRewritesAndKeepsExternalInNewTab() {
        String html = renderer.renderSafeHtml("[a](https://a.example/p) [b](https://b.example/q)",
                href -> href.contains("a.example") ? new LinkRewrite("/posts/3", true, null, null) : null);
        assertTrue(html.contains("href=\"/posts/3\""));
        assertTrue(html.contains("link-internal"));
        int aStart = html.indexOf("/posts/3");
        String aTag = html.substring(html.lastIndexOf("<a", aStart), html.indexOf("</a>", aStart));
        assertFalse(aTag.contains("_blank"));
        assertTrue(html.contains("target=\"_blank\""));
    }

    @Test
    void waybackAvailabilityParsingAndSsrfGuard() {
        String ok = "{\"archived_snapshots\":{\"closest\":{\"status\":\"200\",\"available\":true,"
                + "\"url\":\"http://web.archive.org/web/20120101/http://x.example/\",\"timestamp\":\"20120101\"}}}";
        assertEquals("https://web.archive.org/web/20120101/http://x.example/",
                ExternalLinkCheckService.parseWaybackAvailability(ok));
        assertNull(ExternalLinkCheckService.parseWaybackAvailability("{\"archived_snapshots\":{}}"));

        assertTrue(ExternalLinkCheckService.isDead(null));
        assertTrue(ExternalLinkCheckService.isDead(404));
        assertTrue(ExternalLinkCheckService.isDead(503));
        assertFalse(ExternalLinkCheckService.isDead(403));
        assertFalse(ExternalLinkCheckService.isDead(999));
        assertFalse(ExternalLinkCheckService.isDead(200));

        assertFalse(ExternalLinkCheckService.isSafePublicHost(URI.create("http://127.0.0.1/admin")));
        assertFalse(ExternalLinkCheckService.isSafePublicHost(URI.create("http://192.168.1.10/")));
        assertFalse(ExternalLinkCheckService.isSafePublicHost(URI.create("ftp://example.com/")));

        assertEquals("https://web.archive.org/web/20210415120000/https://azlogos.eu/yayi-olmayan-il/",
                ExternalLinkCheckService.parseWaybackCdx(
                        "[[\"timestamp\",\"original\"],[\"20210415120000\",\"https://azlogos.eu/yayi-olmayan-il/\"]]"));
        assertNull(ExternalLinkCheckService.parseWaybackCdx("[]"));

        URI u = ExternalLinkCheckService.toSafeAsciiUri("https://rasional.org/özünənəzarət");
        assertNotNull(u);
        assertEquals("rasional.org", u.getHost());
    }

    private LinkRewrite rewrite(LinkView v) {
        return PostLinkService.rewrite(v, v.originalUrl());
    }
}
