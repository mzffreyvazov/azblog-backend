package com.azblog.azblog_backend.post;

/**
 * Render-time rewrite for a single {@code <a href>} inside a mirrored post.
 *
 * @param href     replacement URL
 * @param internal true when it stays inside azblog (same tab, no rel=noopener)
 * @param title    optional tooltip (e.g. the Wayback rescue notice)
 * @param cssClass optional extra CSS class
 */
public record LinkRewrite(String href, boolean internal, String title, String cssClass) {
}
