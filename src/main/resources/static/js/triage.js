(function () {
    const root = document.getElementById('authorFilter');
    const trigger = document.getElementById('authorFilterTrigger');
    const menu = document.getElementById('authorDropdownMenu');
    const input = document.getElementById('authorSearchInput');
    const emptyMsg = document.getElementById('authorEmptyMsg');
    if (!root || !trigger || !menu || !input) return;

    const options = Array.from(menu.querySelectorAll('.author-option[data-author-name]'));

    function foldAz(str) {
        return (str || '')
            .toLocaleLowerCase('az')
            .replace(/ə/g, 'a')
            .replace(/ı/g, 'i')
            .replace(/ö/g, 'o')
            .replace(/ü/g, 'u')
            .replace(/ğ/g, 'g')
            .replace(/ş/g, 's')
            .replace(/ç/g, 'c');
    }

    function openMenu() {
        menu.hidden = false;
        trigger.setAttribute('aria-expanded', 'true');
        input.value = '';
        filterOptions('');
        setTimeout(() => input.focus(), 0);
    }

    function closeMenu() {
        menu.hidden = true;
        trigger.setAttribute('aria-expanded', 'false');
    }

    function filterOptions(term) {
        const raw = (term || '').trim().toLocaleLowerCase('az');
        const folded = foldAz(raw).replace(/e/g, 'a');
        let visible = 0;
        for (const opt of options) {
            const name = opt.getAttribute('data-author-name') || '';
            const rawName = name.toLocaleLowerCase('az');
            const foldedName = foldAz(name).replace(/e/g, 'a');
            const match = !raw || rawName.includes(raw) || foldedName.includes(folded);
            opt.hidden = !match;
            if (match) visible++;
        }
        if (emptyMsg) {
            emptyMsg.hidden = visible > 0;
        }
    }

    trigger.addEventListener('click', function () {
        if (menu.hidden) openMenu();
        else closeMenu();
    });

    input.addEventListener('input', function () {
        filterOptions(input.value);
    });

    document.addEventListener('click', function (e) {
        if (!root.contains(e.target)) closeMenu();
    });

    document.addEventListener('keydown', function (e) {
        if (e.key === 'Escape' && !menu.hidden) {
            closeMenu();
            trigger.focus();
        }
    });
})();

(function () {
    const queue = document.querySelector('.triage-queue');
    const toast = document.getElementById('triageToast');
    if (!queue) return;

    const activeStatus = queue.getAttribute('data-active-status') || '';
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

    function updateStatusCounts(counts) {
        if (!counts) return;
        document.querySelectorAll('.status-tab[data-status-tab]').forEach(function (tab) {
            const key = tab.getAttribute('data-status-tab');
            const badge = tab.querySelector('.status-tab-count');
            if (badge && Object.prototype.hasOwnProperty.call(counts, key)) {
                badge.textContent = counts[key];
            }
        });
    }

    queue.addEventListener('submit', async function (e) {
        const form = e.target;
        const submitter = e.submitter;

        // Handle Publish / Feature / Reject in place without page reload or scroll jump
        if (form.classList.contains('triage-actions') && submitter && submitter.hasAttribute('data-triage-action')) {
            e.preventDefault();
            const actionUrl = submitter.getAttribute('formaction') || form.getAttribute('action');
            if (!actionUrl) return;

            const item = form.closest('.triage-item');
            const buttons = form.querySelectorAll('button');
            buttons.forEach(b => { b.disabled = true; });

            try {
                const resp = await fetch(actionUrl, {
                    method: 'POST',
                    body: new FormData(form),
                    headers: { 'X-Requested-With': 'XMLHttpRequest' }
                });
                if (!resp.ok) throw new Error('HTTP ' + resp.status);
                const data = await resp.json();
                updateStatusCounts(data.statusCounts);
                showToast(data.message || 'Yeniləndi.', false);

                if (item && data.newStatus && data.newStatus !== activeStatus) {
                    item.classList.add('is-removing');
                    setTimeout(function () {
                        item.remove();
                    }, 180);
                } else {
                    buttons.forEach(b => { b.disabled = false; });
                }
            } catch (err) {
                buttons.forEach(b => { b.disabled = false; });
                showToast('Xəta baş verdi. Yenidən cəhd edin.', true);
            }
            return;
        }

        // Handle inline topic edits in place too
        if (form.classList.contains('triage-topics-form')) {
            e.preventDefault();
            const actionUrl = form.getAttribute('action');
            if (!actionUrl) return;
            const saveBtn = form.querySelector('button[type="submit"]');
            if (saveBtn) saveBtn.disabled = true;

            try {
                const resp = await fetch(actionUrl, {
                    method: 'POST',
                    body: new FormData(form),
                    headers: { 'X-Requested-With': 'XMLHttpRequest' }
                });
                if (!resp.ok) throw new Error('HTTP ' + resp.status);
                const data = await resp.json();
                const row = form.closest('.triage-topics-row');
                const pills = row ? row.querySelector('.triage-topics-pills') : null;
                if (pills && Array.isArray(data.topics)) {
                    const nodes = data.topics.map(function (name) {
                        const span = document.createElement('span');
                        span.className = 'triage-topic-pill';
                        span.textContent = name;
                        return span;
                    });
                    const manual = document.createElement('span');
                    manual.className = 'triage-topic-manual';
                    manual.textContent = 'əl ilə';
                    nodes.push(manual);
                    pills.replaceChildren(...nodes);
                }
                const details = form.closest('details');
                if (details) details.open = false;
                showToast(data.message || 'Mövzular yeniləndi.', false);
            } catch (err) {
                showToast('Mövzular saxlanarkən xəta baş verdi.', true);
            } finally {
                if (saveBtn) saveBtn.disabled = false;
            }
        }
    });
})();
