package com.azblog.azblog_backend;

import com.azblog.azblog_backend.link.PostLinkRepository;
import com.azblog.azblog_backend.link.PostLinkRepository.LinkView;
import com.azblog.azblog_backend.link.PostLinkService;
import com.azblog.azblog_backend.post.LinkRewrite;
import com.azblog.azblog_backend.post.MarkdownRendererService;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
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
    void waybackAvailabilityParsingAndSsrfGuard() throws Exception {
        Class<?> c = Class.forName("com.azblog.azblog_backend.link.ExternalLinkCheckService");
        Method parse = c.getDeclaredMethod("parseWaybackAvailability", String.class);
        parse.setAccessible(true);
        String ok = "{\"archived_snapshots\":{\"closest\":{\"status\":\"200\",\"available\":true,"
                + "\"url\":\"http://web.archive.org/web/20120101/http://x.example/\",\"timestamp\":\"20120101\"}}}";
        assertEquals("https://web.archive.org/web/20120101/http://x.example/", parse.invoke(null, ok));
        assertNull(parse.invoke(null, "{\"archived_snapshots\":{}}"));

        Method dead = c.getDeclaredMethod("isDead", Integer.class);
        dead.setAccessible(true);
        assertTrue((boolean) dead.invoke(null, (Integer) null));
        assertTrue((boolean) dead.invoke(null, 404));
        assertTrue((boolean) dead.invoke(null, 503));
        assertFalse((boolean) dead.invoke(null, 403));
        assertFalse((boolean) dead.invoke(null, 999));
        assertFalse((boolean) dead.invoke(null, 200));

        Method safe = c.getDeclaredMethod("isSafePublicHost", URI.class);
        safe.setAccessible(true);
        assertFalse((boolean) safe.invoke(null, URI.create("http://127.0.0.1/admin")));
        assertFalse((boolean) safe.invoke(null, URI.create("http://192.168.1.10/")));
        assertFalse((boolean) safe.invoke(null, URI.create("ftp://example.com/")));

        Method cdx = c.getDeclaredMethod("parseWaybackCdx", String.class);
        cdx.setAccessible(true);
        assertEquals("https://web.archive.org/web/20210415120000/https://azlogos.eu/yayi-olmayan-il/",
                cdx.invoke(null, "[[\"timestamp\",\"original\"],[\"20210415120000\",\"https://azlogos.eu/yayi-olmayan-il/\"]]"));
        assertNull(cdx.invoke(null, "[]"));

        Method toAscii = c.getDeclaredMethod("toSafeAsciiUri", String.class);
        toAscii.setAccessible(true);
        URI u = (URI) toAscii.invoke(null, "https://rasional.org/özünənəzarət");
        assertNotNull(u);
        assertEquals("rasional.org", u.getHost());
    }

    private LinkRewrite rewrite(LinkView v) {
        try {
            Method m = PostLinkService.class.getDeclaredMethod("rewrite", LinkView.class, String.class);
            m.setAccessible(true);
            return (LinkRewrite) m.invoke(null, v, v.originalUrl());
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }
}
