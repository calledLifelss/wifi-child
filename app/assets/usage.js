(() => {
  'use strict';
  const native = window.AndroidUsage;
  const byId = id => document.getElementById(id);
  const child = byId('child-view');
  const track = child.querySelector('.track');
  const GB = 1024 ** 3;
  const defaults = { limitGB: 3, usedBytes: 0, bonusPct: 0, tempUntil: 0, yellow: 70, orange: 90 };

  // Standalone previews have their own in-memory settings. Android owns all real usage.
  function previewStore() {
    const sample = Number(new URLSearchParams(location.search).get('preview')) || 0;
    const data = { ...defaults, usedBytes: sample / 100 * defaults.limitGB * GB, parentPin: '1234' };
    const clock = new Intl.DateTimeFormat('en-GB', {
      timeZone: 'Asia/Tehran', hour12: false, hour: '2-digit', minute: '2-digit', second: '2-digit'
    });
    function midnight() {
      const now = new Date();
      const [h, m, s] = clock.format(now).split(':').map(Number);
      return now.getTime() - now.getMilliseconds() + (86400 - h * 3600 - m * 60 - s) * 1000;
    }
    let next = midnight();
    function resetToday() { Object.assign(data, { usedBytes: 0, bonusPct: 0, tempUntil: 0 }); }
    return {
      snapshot() {
        if (Date.now() >= next) { resetToday(); next = midnight(); }
        const locked = data.usedBytes >= data.limitGB * GB * (1 + data.bonusPct / 100) && Date.now() >= data.tempUntil;
        return JSON.stringify({ ...data, locked, midnightIn: next - Date.now() });
      },
      checkPin: pin => pin === data.parentPin,
      save: json => Object.assign(data, JSON.parse(json)),
      resetToday
    };
  }

  const store = native || previewStore();
  function read() {
    const raw = JSON.parse(store.snapshot());
    const state = { locked: raw.locked, midnightIn: raw.midnightIn };
    for (const key of Object.keys(defaults)) {
      const value = Number(raw[key]);
      state[key] = Number.isFinite(value) && value > 0 ? value : defaults[key];
    }
    const total = state.limitGB * GB * (1 + state.bonusPct / 100);
    state.percent = Math.min(100, state.usedBytes / total * 100);
    return state;
  }

  function duration(ms) {
    const minutes = Math.max(1, Math.ceil(ms / 60000));
    if (minutes < 60) return `${minutes}m`;
    return `${Math.floor(minutes / 60)}h ${minutes % 60}m`;
  }

  let timeout;
  function refresh() {
    clearTimeout(timeout);
    const state = read();
    const { percent, locked, midnightIn, yellow, orange, tempUntil } = state;
    const temp = Math.min(tempUntil - Date.now(), midnightIn);
    const level = locked ? 'locked' : percent >= orange ? 'orange' : percent >= yellow ? 'yellow' : 'normal';
    if (child.dataset.level !== level) {
      child.dataset.level = level;
      const mood = locked ? 'sad' : 'happy';
      byId('sponge').src = `img/sponge-${mood}.png`;
      byId('starfish').src = `img/patrick-${mood}.png`;
    }
    byId('blocked').toggleAttribute('hidden', !locked);
    byId('label').textContent = locked ? 'Limit reached' : temp > 0 ? 'Temporarily unlocked' : 'Used today';
    byId('percent-display').textContent = Math.floor(percent);
    byId('progress-fill').style.width = `${percent}%`;
    track.setAttribute('aria-valuenow', Math.floor(percent));
    byId('timer').textContent = temp > 0 ? `Unlocked for ${duration(temp)}` : `Resets in ${duration(midnightIn)}`;
    if (window.renderParent) window.renderParent(state);
    if (!document.hidden) timeout = setTimeout(refresh, Math.max(50, Math.min(5000, midnightIn, temp > 0 ? temp : Infinity)));
  }

  window.usage = {
    read, refresh,
    save: settings => store.save(JSON.stringify(settings)),
    reset: () => store.resetToday(),
    checkPin: pin => store.checkPin(pin)
  };
  document.addEventListener('visibilitychange', () => {
    if (document.hidden) clearTimeout(timeout);
    else refresh();
  });
  refresh();
})();
