(function () {
    document.addEventListener('click', function (e) {
        const facade = e.target.closest('.reader-video-facade');
        if (!facade || facade.getAttribute('data-loaded') === '1') return;
        const embedUrl = facade.getAttribute('data-embed-url');
        if (!embedUrl || !embedUrl.startsWith('https://www.youtube-nocookie.com/embed/')) return;
        facade.setAttribute('data-loaded', '1');
        const iframe = document.createElement('iframe');
        iframe.src = embedUrl;
        iframe.title = facade.getAttribute('data-video-title') || 'YouTube video';
        iframe.loading = 'lazy';
        iframe.referrerPolicy = 'strict-origin-when-cross-origin';
        iframe.allow = 'accelerometer; autoplay; clipboard-write; encrypted-media; gyroscope; picture-in-picture; web-share';
        iframe.allowFullscreen = true;
        facade.classList.remove('reader-video-facade');
        facade.replaceChildren(iframe);
    });

    function enhanceScrollableTables() {
        document.querySelectorAll('.reader-body table').forEach(function (table) {
            if (table.scrollWidth > table.clientWidth + 1) {
                table.setAttribute('tabindex', '0');
                table.setAttribute('role', 'region');
                if (!table.hasAttribute('aria-label')) {
                    table.setAttribute('aria-label', 'Sürüşdürülə bilən cədvəl');
                }
            }
        });
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', enhanceScrollableTables);
    } else {
        enhanceScrollableTables();
    }
})();

(function () {
    const toast = document.getElementById('readerToast');
    let toastTimer = null;

    function showToast(msg, isError) {
        if (!toast) return;
        toast.textContent = msg;
        toast.classList.toggle('is-error', Boolean(isError));
        toast.hidden = false;
        if (toastTimer) clearTimeout(toastTimer);
        toastTimer = setTimeout(function () {
            toast.hidden = true;
        }, 3200);
    }

    const topicsForm = document.getElementById('readerTopicsForm');
    if (topicsForm) {
        topicsForm.addEventListener('submit', async function (e) {
            e.preventDefault();
            const btn = topicsForm.querySelector('button[type="submit"]');
            if (btn) btn.disabled = true;
            try {
                const resp = await fetch(topicsForm.getAttribute('action'), {
                    method: 'POST',
                    body: new FormData(topicsForm),
                    headers: { 'X-Requested-With': 'XMLHttpRequest' }
                });
                if (!resp.ok) throw new Error('HTTP ' + resp.status);
                const data = await resp.json();
                const list = document.getElementById('readerTopicsList');
                if (list && Array.isArray(data.topicItems)) {
                    const links = data.topicItems.map(function (item) {
                        const a = document.createElement('a');
                        a.className = 'topic-chip';
                        a.href = '/?topic=' + encodeURIComponent(item.slug);
                        a.textContent = item.nameAz;
                        return a;
                    });
                    list.replaceChildren(...links);
                    list.hidden = data.topicItems.length === 0;
                }
                showToast(data.message || 'Mövzular yeniləndi.', false);
            } catch (err) {
                showToast('Mövzular saxlanarkən xəta baş verdi.', true);
            } finally {
                if (btn) btn.disabled = false;
            }
        });
    }

    const tagsForm = document.getElementById('readerTagsForm');
    if (tagsForm) {
        tagsForm.addEventListener('submit', async function (e) {
            e.preventDefault();
            const btn = tagsForm.querySelector('button[type="submit"]');
            if (btn) btn.disabled = true;
            try {
                const resp = await fetch(tagsForm.getAttribute('action'), {
                    method: 'POST',
                    body: new FormData(tagsForm),
                    headers: { 'X-Requested-With': 'XMLHttpRequest' }
                });
                if (!resp.ok) throw new Error('HTTP ' + resp.status);
                const data = await resp.json();
                const container = document.getElementById('readerRawTags');
                const chips = document.getElementById('readerRawTagsChips');
                const input = document.getElementById('readerTagsInput');
                if (chips && Array.isArray(data.tags)) {
                    const nodes = data.tags.map(function (tag) {
                        const span = document.createElement('span');
                        span.className = 'tag-chip';
                        span.textContent = tag;
                        return span;
                    });
                    chips.replaceChildren(...nodes);
                    if (container) container.hidden = data.tags.length === 0;
                    if (input) input.value = data.tags.join(', ');
                }
                showToast(data.message || 'Teqlər yeniləndi.', false);
            } catch (err) {
                showToast('Teqlər saxlanarkən xəta baş verdi.', true);
            } finally {
                if (btn) btn.disabled = false;
            }
        });
    }
})();
