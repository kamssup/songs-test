// Songs is dark only: set the dark theme and the graphite bar colour before the first paint.
      (function () {
        try {
          document.documentElement.setAttribute('data-theme', 'dark');
          document.querySelector('meta[name=theme-color]').setAttribute('content', '#0e0e10');
        } catch (e) { /* the app sets it when it starts */ }
      })();
