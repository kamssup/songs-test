// The saved theme before the first paint, so the page never flashes the other theme while it starts.
      (function () {
        try {
          var me = JSON.parse(localStorage.getItem('gs.me') || 'null');
          var s = JSON.parse(localStorage.getItem('gs.settings.' + (me && me.id != null ? 'u' + me.id : 'anon')) || localStorage.getItem('gs.settings') || '{}') || {};
          var t = s.theme || 'system';
          var dark = t === 'system' ? !(window.matchMedia && matchMedia('(prefers-color-scheme: light)').matches) : t !== 'light';
          document.documentElement.setAttribute('data-theme', dark ? 'dark' : 'light');
          document.querySelector('meta[name=theme-color]').setAttribute('content', dark ? '#100e1f' : '#f6f4ff');
        } catch (e) { /* storage off: the app sets it when it starts */ }
      })();
