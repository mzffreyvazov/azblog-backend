(function () {
    const THEME_STORAGE_KEY = 'azblog_theme_v1';
    const THEME_COLOR_LIGHT = '#ffffff';
    const THEME_COLOR_DARK = '#141413';

    function readThemeOverride() {
        try {
            const value = window.localStorage.getItem(THEME_STORAGE_KEY);
            if (value === 'light' || value === 'dark') {
                return value;
            }
        } catch (e) {
            // Ignore storage access errors in private/restricted modes
        }
        return null;
    }

    function writeThemeOverride(override) {
        try {
            if (override === 'light' || override === 'dark') {
                window.localStorage.setItem(THEME_STORAGE_KEY, override);
            } else {
                window.localStorage.removeItem(THEME_STORAGE_KEY);
            }
        } catch (e) {
            // Ignore storage quota / private-mode errors
        }
    }

    function systemTheme() {
        return (window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches)
            ? 'dark'
            : 'light';
    }

    function applyTheme(override) {
        const resolved = override || systemTheme();
        const root = document.documentElement;
        root.setAttribute('data-theme', resolved);
        root.setAttribute('data-theme-pref', override || 'system');

        const colorSchemeMeta = document.querySelector('meta[name="color-scheme"]');
        if (colorSchemeMeta) {
            colorSchemeMeta.setAttribute('content', override || 'light dark');
        }

        const themeColorMeta = document.querySelector('meta[name="theme-color"][data-theme-color]');
        if (themeColorMeta) {
            themeColorMeta.setAttribute('content', resolved === 'dark' ? THEME_COLOR_DARK : THEME_COLOR_LIGHT);
        }

        const label = resolved === 'dark' ? 'İşıqlı rejimə keç' : 'Qaranlıq rejimə keç';
        document.querySelectorAll('[data-theme-toggle]').forEach(function (btn) {
            btn.setAttribute('aria-label', label);
            btn.setAttribute('title', label);
            btn.setAttribute('aria-pressed', resolved === 'dark' ? 'true' : 'false');
        });
    }

    function bindThemeToggle() {
        applyTheme(readThemeOverride());

        document.querySelectorAll('[data-theme-toggle]').forEach(function (btn) {
            btn.addEventListener('click', function () {
                const currentOverride = readThemeOverride();
                const currentSystem = systemTheme();
                const currentResolved = currentOverride || currentSystem;
                const target = currentResolved === 'dark' ? 'light' : 'dark';
                // Store only when diverging from system; remove to restore system-following.
                const nextOverride = target === currentSystem ? null : target;
                writeThemeOverride(nextOverride);
                applyTheme(nextOverride);
            });
        });

        if (window.matchMedia) {
            const mediaQuery = window.matchMedia('(prefers-color-scheme: dark)');
            const onSystemChange = function () {
                if (readThemeOverride() === null) {
                    applyTheme(null);
                }
            };
            if (typeof mediaQuery.addEventListener === 'function') {
                mediaQuery.addEventListener('change', onSystemChange);
            } else if (typeof mediaQuery.addListener === 'function') {
                mediaQuery.addListener(onSystemChange);
            }
        }

        window.addEventListener('storage', function (e) {
            if (e.key === THEME_STORAGE_KEY || e.key === null) {
                applyTheme(readThemeOverride());
            }
        });
    }

    function pinActiveItemInScroller(container, activeSelector) {
        if (!container) return;
        const maxScroll = container.scrollWidth - container.clientWidth;
        if (maxScroll <= 1) return;

        const active = container.querySelector(activeSelector);
        if (!active) return;

        const barRect = container.getBoundingClientRect();
        const itemRect = active.getBoundingClientRect();
        const itemCenterInBar = (itemRect.left - barRect.left) + container.scrollLeft + (itemRect.width / 2);
        const targetLeft = itemCenterInBar - (container.clientWidth / 2);
        container.scrollLeft = Math.max(0, Math.min(maxScroll, Math.round(targetLeft)));
    }

    function bindScrollerEdgeHints(scrollers) {
        const supportsScrollTimeline = Boolean(
            window.CSS && typeof window.CSS.supports === 'function' && window.CSS.supports('animation-timeline', 'scroll()')
        );
        if (supportsScrollTimeline || typeof window.IntersectionObserver !== 'function') {
            return;
        }

        scrollers.forEach(function (entry) {
            const container = entry.el;
            const items = container.querySelectorAll(entry.itemSelector);
            if (items.length < 2) return;
            const first = items[0];
            const last = items[items.length - 1];

            const observer = new window.IntersectionObserver(function (entries) {
                entries.forEach(function (ioEntry) {
                    if (ioEntry.target === first) {
                        container.classList.toggle('more-start', ioEntry.intersectionRatio < 1);
                    } else if (ioEntry.target === last) {
                        container.classList.toggle('more-end', ioEntry.intersectionRatio < 1);
                    }
                });
            }, { root: container, threshold: 1, rootMargin: '1px' });

            observer.observe(first);
            observer.observe(last);
        });
    }

    function bindHorizontalScrollerPinning() {
        const scrollers = [];
        document.querySelectorAll('.topic-bar').forEach(function (el) {
            scrollers.push({ el: el, itemSelector: '.topic-pill', selector: '.topic-pill.is-active', touched: false });
        });
        document.querySelectorAll('.status-tabs').forEach(function (el) {
            scrollers.push({ el: el, itemSelector: '.status-tab', selector: '.status-tab.is-active', touched: false });
        });
        if (scrollers.length === 0) return;

        scrollers.forEach(function (entry) {
            const markTouched = function () {
                entry.touched = true;
            };
            entry.el.addEventListener('pointerdown', markTouched, { passive: true });
            entry.el.addEventListener('touchstart', markTouched, { passive: true });
            entry.el.addEventListener('wheel', markTouched, { passive: true });
        });

        function pinAll(force) {
            scrollers.forEach(function (entry) {
                if (force || !entry.touched) {
                    pinActiveItemInScroller(entry.el, entry.selector);
                }
            });
        }

        pinAll(true);
        if (typeof window.requestAnimationFrame === 'function') {
            window.requestAnimationFrame(function () {
                pinAll(false);
            });
        }

        if (document.fonts && document.fonts.ready && typeof document.fonts.ready.then === 'function') {
            document.fonts.ready.then(function () {
                pinAll(false);
            });
        }

        window.addEventListener('pageshow', function () {
            pinAll(true);
        });

        let resizeTimer = null;
        window.addEventListener('resize', function () {
            if (resizeTimer) clearTimeout(resizeTimer);
            resizeTimer = setTimeout(function () {
                pinAll(false);
            }, 120);
        });

        bindScrollerEdgeHints(scrollers);
    }

    function handleMediaFallback(img) {
        if (!img) return;
        if (img.dataset.fallback) {
            const fallbackUrl = img.dataset.fallback;
            img.dataset.fallback = '';
            img.src = fallbackUrl;
            return;
        }
        img.dataset.mediaFailed = '1';
        img.classList.add('is-hidden');
        const mediaWrap = img.closest('.post-media');
        const placeholder = mediaWrap ? mediaWrap.querySelector('.media-placeholder') : img.nextElementSibling;
        if (placeholder) {
            placeholder.classList.remove('is-hidden');
        }
    }

    function bindMenuToggle() {
        const header = document.getElementById('site-header');
        const toggle = document.querySelector('[data-menu-toggle]');
        if (!header || !toggle) return;

        function setOpen(open) {
            header.classList.toggle('menu-open', open);
            toggle.setAttribute('aria-expanded', open ? 'true' : 'false');
            toggle.setAttribute('aria-label', open ? 'Menyunu bağla' : 'Menyunu aç');
        }

        toggle.addEventListener('click', function () {
            setOpen(!header.classList.contains('menu-open'));
        });

        document.addEventListener('keydown', function (e) {
            if (e.key === 'Escape' && header.classList.contains('menu-open')) {
                setOpen(false);
                toggle.focus();
            }
        });

        document.addEventListener('click', function (e) {
            if (header.classList.contains('menu-open') && !header.contains(e.target)) {
                setOpen(false);
            }
        });
    }

    function recoverEarlyImageFailures() {
        document.querySelectorAll('img[data-media-fallback]').forEach(function (img) {
            if (img.dataset.mediaFailed === '1') return;
            if (img.complete && img.naturalWidth === 0) {
                handleMediaFallback(img);
            }
        });
    }

    // error events on <img> do not bubble, so listen in the capture phase.
    document.addEventListener('error', function (e) {
        const target = e.target;
        if (target && target.tagName === 'IMG' && target.hasAttribute('data-media-fallback')) {
            handleMediaFallback(target);
        }
    }, true);

    function init() {
        bindThemeToggle();
        bindMenuToggle();
        bindHorizontalScrollerPinning();
        recoverEarlyImageFailures();
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', init);
    } else {
        init();
    }
})();
