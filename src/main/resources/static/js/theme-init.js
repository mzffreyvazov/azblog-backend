(function () {
    var STORAGE_KEY = 'azblog_theme_v1';
    var LIGHT_BG = '#ffffff';
    var DARK_BG = '#141413';

    function readOverride() {
        try {
            var value = window.localStorage.getItem(STORAGE_KEY);
            if (value === 'light' || value === 'dark') {
                return value;
            }
        } catch (e) {
            // Ignore storage access errors in restricted/private contexts
        }
        return null;
    }

    function systemIsDark() {
        return Boolean(window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches);
    }

    var override = readOverride();
    var resolved = override || (systemIsDark() ? 'dark' : 'light');
    var root = document.documentElement;
    root.setAttribute('data-theme', resolved);
    root.setAttribute('data-theme-pref', override || 'system');

    var colorSchemeMeta = document.querySelector('meta[name="color-scheme"]');
    if (colorSchemeMeta) {
        colorSchemeMeta.setAttribute('content', override || 'light dark');
    }

    var themeColorMeta = document.querySelector('meta[name="theme-color"][data-theme-color]');
    if (themeColorMeta) {
        themeColorMeta.setAttribute('content', resolved === 'dark' ? DARK_BG : LIGHT_BG);
    }
})();
