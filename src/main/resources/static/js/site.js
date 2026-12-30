(function () {
    const THEME_STORAGE_KEY = 'azblog_theme_v1';
    const THEME_COLOR_LIGHT = '#ffffff';
    const THEME_COLOR_DARK = '#141413';

    function readThemePref() {
        try {
            const value = window.localStorage.getItem(THEME_STORAGE_KEY);
            if (value === 'light' || value === 'dark') {
                return value;
            }
        } catch (e) {
            // Ignore storage access errors in private/restricted modes
        }
        return 'system';
    }

    function writeThemePref(pref) {
        try {
            if (pref === 'light' || pref === 'dark') {
                window.localStorage.setItem(THEME_STORAGE_KEY, pref);
            } else {
                window.localStorage.removeItem(THEME_STORAGE_KEY);
            }
        } catch (e) {
            // Ignore storage quota / private-mode errors
        }
    }

    function systemIsDark() {
        return Boolean(window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches);
    }

    function nextThemePref(currentPref, isDarkSystem) {
        if (isDarkSystem) {
            if (currentPref === 'system') return 'light';
            if (currentPref === 'light') return 'dark';
            return 'system';
        }
        if (currentPref === 'system') return 'dark';
        if (currentPref === 'dark') return 'light';
        return 'system';
    }

    function describeThemeAction(pref, resolved, isDarkSystem) {
        const currentLabel = pref === 'system'
            ? (resolved === 'dark' ? 'Sistem (qaranlıq)' : 'Sistem (işıqlı)')
            : (pref === 'dark' ? 'Qaranlıq' : 'İşıqlı');
        const nextPref = nextThemePref(pref, isDarkSystem);
        const nextLabel = nextPref === 'dark'
            ? 'Qaranlıq rejimə keç'
            : (nextPref === 'light' ? 'İşıqlı rejimə keç' : 'Sistem rejiminə keç');
        return 'Görünüş: ' + currentLabel + ' — ' + nextLabel;
    }

    function applyTheme(pref) {
        const isDarkSystem = systemIsDark();
        const resolved = pref === 'system' ? (isDarkSystem ? 'dark' : 'light') : pref;
        const root = document.documentElement;
        root.setAttribute('data-theme', resolved);
        root.setAttribute('data-theme-pref', pref);

        const meta = document.querySelector('meta[name="theme-color"][data-theme-color]');
        if (meta) {
            meta.setAttribute('content', resolved === 'dark' ? THEME_COLOR_DARK : THEME_COLOR_LIGHT);
        }

        const label = describeThemeAction(pref, resolved, isDarkSystem);
        document.querySelectorAll('[data-theme-toggle]').forEach(function (btn) {
            btn.setAttribute('aria-label', label);
            btn.setAttribute('title', label);
            btn.setAttribute('data-theme-state', pref);
        });
    }

    function bindThemeToggle() {
        applyTheme(readThemePref());

        document.querySelectorAll('[data-theme-toggle]').forEach(function (btn) {
            btn.addEventListener('click', function () {
                const currentPref = readThemePref();
                const nextPref = nextThemePref(currentPref, systemIsDark());
                writeThemePref(nextPref);
                applyTheme(nextPref);
            });
        });

        if (window.matchMedia) {
            const mediaQuery = window.matchMedia('(prefers-color-scheme: dark)');
            const onSystemChange = function () {
                if (readThemePref() === 'system') {
                    applyTheme('system');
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
                applyTheme(readThemePref());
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

    function bindHorizontalScrollerPinning() {
        const scrollers = [];
        document.querySelectorAll('.topic-bar').forEach(function (el) {
            scrollers.push({ el: el, selector: '.topic-pill.is-active', touched: false });
        });
        document.querySelectorAll('.status-tabs').forEach(function (el) {
            scrollers.push({ el: el, selector: '.status-tab.is-active', touched: false });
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
        toggle.addEventListener('click', function () {
            const open = header.classList.toggle('menu-open');
            toggle.setAttribute('aria-expanded', open ? 'true' : 'false');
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
