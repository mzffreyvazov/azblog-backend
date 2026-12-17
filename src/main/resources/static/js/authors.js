(function () {
    const input = document.getElementById('directorySearchInput');
    const emptyMsg = document.getElementById('directoryEmptyMsg');
    if (!input) return;

    const cards = Array.from(document.querySelectorAll('.directory-card[data-filter-text]'));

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

    input.addEventListener('input', function () {
        const raw = input.value.trim().toLocaleLowerCase('az');
        const folded = foldAz(raw).replace(/e/g, 'a');
        let visible = 0;
        for (const card of cards) {
            const text = card.getAttribute('data-filter-text') || '';
            const rawText = text.toLocaleLowerCase('az');
            const foldedText = foldAz(text).replace(/e/g, 'a');
            const match = !raw || rawText.includes(raw) || foldedText.includes(folded);
            card.hidden = !match;
            if (match) visible++;
        }
        if (emptyMsg) {
            emptyMsg.hidden = visible > 0;
        }
    });
})();
