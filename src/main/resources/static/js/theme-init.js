(function () {
    var STORAGE_KEY = 'azblog_theme_v1';
    var LIGHT_BG = '#ffffff';
    var DARK_BG = '#141413';

    function readPref() {
        try {
            var value = window.localStorage.getItem(STORAGE_KEY);
            if (value === 'light' || value === 'dark') {
                return value;
            }
        } catch (e) {
            // Ignore storage access errors in restricted/private contexts
        }
        return 'system';
    }

    function systemIsDark() {
        return Boolean(window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches);
    }

    function applyTheme(pref) {
        var resolved = pref === 'system' ? (systemIsDark() ? 'dark' : 'light') : pref;
        var root = document.documentElement;
        root.setAttribute('data-theme', resolved);
        root.setAttribute('data-theme-pref', pref);
        var meta = document.querySelector('meta[name="theme-color"][data-theme-color]');
        if (meta) {
            meta.setAttribute('content', resolved === 'dark' ? DARK_BG : LIGHT_BG);
        }
        return resolved;
    }

    applyTheme(readPref());
})();
