// A clock for a tab in the background. Browsers slow a silent background tab's timers to one a minute, and a tab that
// casts is silent; a worker's timers keep time.
setInterval(() => postMessage(0), 1000);
