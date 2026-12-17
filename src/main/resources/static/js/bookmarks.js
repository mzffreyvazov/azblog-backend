(function () {
    const STORAGE_KEY = 'azblog_saved_posts_v1';
    const MAX_SAVED = 200;

    function loadSaved() {
        try {
            const raw = window.localStorage.getItem(STORAGE_KEY);
            if (!raw) return [];
            const parsed = JSON.parse(raw);
            if (!Array.isArray(parsed)) return [];
            return parsed
                .filter(item => item && Number.isInteger(item.id) && item.id > 0)
                .slice(0, MAX_SAVED);
        } catch (e) {
            return [];
        }
    }

    function persistSaved(items) {
        try {
            window.localStorage.setItem(STORAGE_KEY, JSON.stringify(items.slice(0, MAX_SAVED)));
        } catch (e) {
            // Ignore quota / private-mode storage errors
        }
    }

    function isSaved(postId) {
        return loadSaved().some(item => item.id === postId);
    }

    function toggleSaved(postId) {
        const items = loadSaved();
        const idx = items.findIndex(item => item.id === postId);
        let savedNow;
        if (idx >= 0) {
            items.splice(idx, 1);
            savedNow = false;
        } else {
            items.unshift({ id: postId, savedAt: Date.now() });
            savedNow = true;
        }
        persistSaved(items);
        syncAllButtons();
        syncNavBadge();
        return savedNow;
    }

    function clearAllSaved() {
        persistSaved([]);
        syncAllButtons();
        syncNavBadge();
    }

    function syncNavBadge() {
        const badge = document.getElementById('savedNavCount');
        if (!badge) return;
        const count = loadSaved().length;
        badge.textContent = String(count);
        badge.hidden = count === 0;
    }

    function updateButtonVisual(btn, saved) {
        btn.classList.toggle('is-saved', saved);
        btn.setAttribute('aria-pressed', saved ? 'true' : 'false');
        const label = saved ? 'Saxlanıb (çıxarmaq üçün kliklə)' : 'Sonra oxumaq üçün saxla';
        btn.setAttribute('title', label);
        btn.setAttribute('aria-label', label);
        const textNode = btn.querySelector('[data-bookmark-label]');
        if (textNode) {
            textNode.textContent = saved ? 'Saxlanıb' : 'Sonra oxu';
        }
    }

    function syncAllButtons() {
        const savedSet = new Set(loadSaved().map(item => item.id));
        document.querySelectorAll('[data-bookmark-btn]').forEach(function (btn) {
            const id = parseInt(btn.getAttribute('data-post-id'), 10);
            if (!Number.isInteger(id)) return;
            updateButtonVisual(btn, savedSet.has(id));
        });
    }

    function isSafeHttpUrl(url) {
        if (typeof url !== 'string') return false;
        return /^https?:\/\//i.test(url.trim());
    }

    function isSafeLocalPath(url) {
        if (typeof url !== 'string') return false;
        return /^\/(?!\/)/.test(url.trim());
    }

    function safeImageUrl(url) {
        if (isSafeHttpUrl(url) || isSafeLocalPath(url)) {
            return url.trim();
        }
        return '';
    }

    function escapeHtml(str) {
        return String(str == null ? '' : str)
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;')
            .replace(/'/g, '&#39;');
    }

    function bookmarkIconSvg() {
        return '<svg class="bookmark-icon" viewBox="0 0 24 24" width="16" height="16" aria-hidden="true">' +
            '<path d="M6 3h12a1 1 0 0 1 1 1v17l-7-4-7 4V4a1 1 0 0 1 1-1z" fill="currentColor" stroke="currentColor" stroke-width="1.6" stroke-linejoin="round"/>' +
            '</svg>';
    }

    function buildCardElement(post) {
        const isExternal = post.hostingMode === 'EXTERNAL_LINK';
        const article = document.createElement('article');
        article.className = 'post-card';
        article.setAttribute('data-saved-card-id', String(post.id));

        const href = isExternal
            ? (isSafeHttpUrl(post.canonicalUrl) ? post.canonicalUrl.trim() : '#')
            : (isSafeLocalPath(post.readerUrl) ? post.readerUrl.trim() : '#');
        const targetAttrs = isExternal && href !== '#' ? ' target="_blank" rel="noopener noreferrer"' : '';

        const safeCoverUrl = safeImageUrl(post.coverImageUrl);
        const safePlaceholderUrl = safeImageUrl(post.placeholderUrl);
        let imgHtml = '';
        const hasFallback = Boolean(safeCoverUrl || safePlaceholderUrl);
        if (safeCoverUrl) {
            imgHtml = '<img src="' + escapeHtml(safeCoverUrl) + '"' +
                ' alt="' + escapeHtml(post.title) + '"' +
                ' loading="lazy" decoding="async"' +
                ' data-fallback="' + escapeHtml(safePlaceholderUrl) + '"' +
                ' onerror="if (this.dataset.fallback) { var f = this.dataset.fallback; this.dataset.fallback = \'\'; this.src = f; } else { this.onerror = null; this.style.display = \'none\'; this.nextElementSibling.style.display = \'flex\'; }">';
        } else if (safePlaceholderUrl) {
            imgHtml = '<img src="' + escapeHtml(safePlaceholderUrl) + '"' +
                ' alt="' + escapeHtml(post.title) + '"' +
                ' loading="lazy" decoding="async"' +
                ' onerror="this.onerror = null; this.style.display = \'none\'; this.nextElementSibling.style.display = \'flex\';">';
        }

        const placeholderTag = isExternal
            ? 'Aktiv bloq'
            : (post.waybackUrl ? 'Wayback arxivi' : 'Tarixi güzgü');
        const kickerText = isExternal
            ? '/ ' + post.domainLabel
            : (post.waybackUrl ? '/ arxiv' : '/ ' + post.domainLabel + ' · güzgü');
        const featuredHtml = post.curationStatus === 'FEATURED'
            ? '<span class="post-kicker-featured">· Seçilmiş</span>'
            : '';

        let topicsHtml = '';
        if (Array.isArray(post.topics) && post.topics.length > 0) {
            topicsHtml = '<div class="card-topics">' +
                post.topics.map(t => '<span class="card-topic-tag">' + escapeHtml(t) + '</span>').join('') +
                '</div>';
        }

        const sourceHtml = isExternal
            ? '<span class="meta-source"><span>' + escapeHtml(post.author) + '</span> <span class="meta-ext-arrow" aria-hidden="true">↗</span></span>'
            : '<span class="meta-source">' + escapeHtml(post.author) + '</span>';

        article.innerHTML =
            '<button type="button" class="card-bookmark-btn is-saved" data-bookmark-btn data-post-id="' + post.id + '" aria-pressed="true" title="Saxlanıb (çıxarmaq üçün kliklə)" aria-label="Saxlanıb (çıxarmaq üçün kliklə)">' +
                bookmarkIconSvg() +
            '</button>' +
            '<a href="' + escapeHtml(href) + '"' + targetAttrs + ' class="post-card-link">' +
                '<div class="post-media">' +
                    imgHtml +
                    '<div class="media-placeholder" style="display:' + (hasFallback ? 'none' : 'flex') + ';">' +
                        '<span class="media-placeholder-year">' + escapeHtml(post.year) + '</span>' +
                        '<div class="media-placeholder-meta">' +
                            '<span class="media-placeholder-tag">' + escapeHtml(placeholderTag) + '</span>' +
                            '<span class="media-placeholder-blog">' + escapeHtml(post.blogName) + '</span>' +
                        '</div>' +
                    '</div>' +
                '</div>' +
                '<div class="post-kicker">' +
                    '<span>' + escapeHtml(kickerText) + '</span>' +
                    featuredHtml +
                '</div>' +
                '<h2 class="post-title">' + escapeHtml(post.title) + '</h2>' +
                '<p class="post-excerpt">' + escapeHtml(post.excerpt) + '</p>' +
                topicsHtml +
                '<div class="post-meta-row">' +
                    '<div class="meta-date">' +
                        '<span class="meta-day">' + escapeHtml(post.day) + '</span>' +
                        '<span class="meta-month-year">' +
                            '<span>' + escapeHtml(post.shortMonth) + '</span>' +
                            '<span>' + escapeHtml(post.year) + '</span>' +
                        '</span>' +
                    '</div>' +
                    sourceHtml +
                '</div>' +
            '</a>';

        return article;
    }

    async function renderSavedPage() {
        const grid = document.getElementById('savedGrid');
        if (!grid) return;

        const loadingEl = document.getElementById('savedLoading');
        const emptyEl = document.getElementById('savedEmpty');
        const errorEl = document.getElementById('savedError');
        const summaryEl = document.getElementById('savedSummary');
        const clearBtn = document.getElementById('savedClearAllBtn');

        const saved = loadSaved();
        if (saved.length === 0) {
            grid.hidden = true;
            grid.innerHTML = '';
            if (loadingEl) loadingEl.hidden = true;
            if (errorEl) errorEl.hidden = true;
            if (summaryEl) summaryEl.hidden = true;
            if (clearBtn) clearBtn.hidden = true;
            if (emptyEl) emptyEl.hidden = false;
            return;
        }

        if (emptyEl) emptyEl.hidden = true;
        if (errorEl) errorEl.hidden = true;
        if (loadingEl) loadingEl.hidden = false;

        try {
            const resp = await fetch('/api/posts/batch', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ ids: saved.map(item => item.id) })
            });
            if (!resp.ok) throw new Error('HTTP ' + resp.status);
            const posts = await resp.json();

            if (loadingEl) loadingEl.hidden = true;

            if (!Array.isArray(posts) || posts.length === 0) {
                grid.hidden = true;
                grid.innerHTML = '';
                if (summaryEl) summaryEl.hidden = true;
                if (clearBtn) clearBtn.hidden = true;
                if (emptyEl) emptyEl.hidden = false;
                return;
            }

            grid.innerHTML = '';
            posts.forEach(function (post) {
                grid.appendChild(buildCardElement(post));
            });
            grid.hidden = false;
            if (summaryEl) {
                summaryEl.textContent = posts.length + ' yazı saxlanıb';
                summaryEl.hidden = false;
            }
            if (clearBtn) clearBtn.hidden = false;
        } catch (err) {
            if (loadingEl) loadingEl.hidden = true;
            if (errorEl) errorEl.hidden = false;
        }
    }

    function updateSavedPageSummary() {
        const grid = document.getElementById('savedGrid');
        if (!grid) return;
        const remaining = grid.querySelectorAll('.post-card').length;
        const summaryEl = document.getElementById('savedSummary');
        const clearBtn = document.getElementById('savedClearAllBtn');
        const emptyEl = document.getElementById('savedEmpty');
        if (remaining === 0) {
            grid.hidden = true;
            if (summaryEl) summaryEl.hidden = true;
            if (clearBtn) clearBtn.hidden = true;
            if (emptyEl) emptyEl.hidden = false;
        } else if (summaryEl) {
            summaryEl.textContent = remaining + ' yazı saxlanıb';
        }
    }

    document.addEventListener('click', function (e) {
        const btn = e.target.closest('[data-bookmark-btn]');
        if (!btn) return;
        e.preventDefault();
        e.stopPropagation();

        const id = parseInt(btn.getAttribute('data-post-id'), 10);
        if (!Number.isInteger(id)) return;

        const savedNow = toggleSaved(id);

        // If on /saved page and removed, remove the card smoothly
        const savedCard = btn.closest('[data-saved-card-id]');
        if (savedCard && !savedNow) {
            savedCard.classList.add('is-removing');
            setTimeout(function () {
                savedCard.remove();
                updateSavedPageSummary();
            }, 160);
        }
    });

    document.addEventListener('DOMContentLoaded', function () {
        syncNavBadge();
        syncAllButtons();
        renderSavedPage();

        const clearBtn = document.getElementById('savedClearAllBtn');
        if (clearBtn) {
            clearBtn.addEventListener('click', function () {
                if (!window.confirm('Bütün yadda saxlanmış yazıları siyahıdan təmizləmək istəyirsiniz?')) {
                    return;
                }
                clearAllSaved();
                renderSavedPage();
            });
        }
    });

    window.addEventListener('storage', function (e) {
        if (e.key === STORAGE_KEY) {
            syncNavBadge();
            syncAllButtons();
            renderSavedPage();
        }
    });
})();
