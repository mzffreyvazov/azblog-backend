(function () {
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

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', function () {
            bindMenuToggle();
            recoverEarlyImageFailures();
        });
    } else {
        bindMenuToggle();
        recoverEarlyImageFailures();
    }
})();
