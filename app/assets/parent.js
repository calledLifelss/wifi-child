(() => {
  'use strict';

  const usage = window.usage;
  const byId = id => document.getElementById(id);
  const child = byId('child-view');
  const parent = byId('parent-view');
  const dialog = byId('pin-dialog');
  const openPin = byId('open-pin-btn');
  const GB = 1024 ** 3;

  const paths = {
    back: 'M20 12H4m7-7-7 7 7 7',
    next: 'm9 6 6 6-6 6',
    close: 'm6 6 12 12M18 6 6 18',
    erase: 'M9 5h11a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H9l-7-7zM12 9l6 6m0-6-6 6',
    lock: 'M7 10V7a5 5 0 0 1 10 0v3M6 10h12a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2zM12 15v2',
    moon: 'M20.8 14A9 9 0 0 1 10 3.2 9 9 0 1 0 20.8 14zM17 2v6m-3-3h6',
    reset: 'M3 4v6h6M3 10a9 9 0 1 1 2 8',
    limits: 'M3 7h4m4 0h10M3 17h10m4 0h4M11 7a2 2 0 1 1-4 0 2 2 0 1 1 4 0zm6 10a2 2 0 1 1-4 0 2 2 0 1 1 4 0z',
    gift: 'M3 8h18v5H3zM5 13v8h14v-8M12 8v13m0-13C1 9 5-3 12 8c7-11 11 1 0 0z',
    clock: 'M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0zM12 7v5l3 2'
  };
  const icon = name => `<svg aria-hidden="true" width="22" height="22" viewBox="0 0 24 24"
    fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
    <path d="${paths[name]}"/></svg>`;

  parent.innerHTML = `
    <div class="pc-wrap">
      <header class="pc-row">
        <button type="button" id="back-to-child-btn" aria-label="Back to child view">${icon('back')}</button>
        <h1>Parent controls</h1>
      </header>
      <section class="pc-card" id="pc-summary">
        <div class="pc-row">
          <h2>Today’s usage</h2>
          <span id="pc-status"></span>
        </div>
        <div class="pc-row pc-amount">
          <strong id="pc-used"></strong>
          <span id="pc-total"></span>
          <b id="pc-percent"></b>
        </div>
        <div class="pc-track"><div id="pc-fill"></div></div>
        <p class="pc-reset-time">${icon('moon')}<span>Resets daily at <strong>midnight</strong> (Tehran time)</span></p>
      </section>
      <form class="pc-card" id="pc-settings" novalidate autocomplete="off">
        <h2>${icon('limits')}Daily limit &amp; warnings</h2>
        <label>Daily data limit
          <span class="pc-input"><input id="input-limit-gb" inputmode="decimal" aria-label="Daily data limit in GB" required><span>GB</span></span>
        </label>
        <div class="pc-pair">
          <label><span class="pc-warning">Yellow alert</span>
            <span class="pc-input"><input id="input-warn-yellow" inputmode="numeric" aria-label="Yellow alert percentage" required><span>%</span></span>
          </label>
          <label><span class="pc-warning pc-orange">Orange alert</span>
            <span class="pc-input"><input id="input-warn-orange" inputmode="numeric" aria-label="Orange alert percentage" required><span>%</span></span>
          </label>
        </div>
        <p id="pc-error" role="alert"></p>
        <button type="submit" class="pc-primary">Save settings</button>
      </form>
      <section class="pc-card">
        <h2>${icon('gift')}Bonus data</h2>
        <p id="pc-bonus"></p>
        <div class="pc-pair">
          <button type="button" data-bonus="10">+10%</button>
          <button type="button" data-bonus="25">+25%</button>
        </div>
        <h2 class="pc-divider">${icon('clock')}Temporary unlock</h2>
        <p id="pc-temp"></p>
        <div class="pc-pair">
          <button type="button" data-temp="15">15 min</button>
          <button type="button" data-temp="30">30 min</button>
        </div>
        <button type="button" id="pc-end-unlock" hidden>End unlock now</button>
      </section>
      <section class="pc-card pc-links">
        <button type="button" id="pc-change-pin">${icon('lock')}Change parent PIN${icon('next')}</button>
        <button type="button" id="reset-usage-btn">${icon('reset')}Reset usage${icon('next')}</button>
      </section>
    </div>
    <div id="parent-feedback" role="status"></div>`;

  dialog.setAttribute('aria-labelledby', 'pin-dialog-title');
  dialog.setAttribute('aria-describedby', 'pc-prompt');
  dialog.innerHTML = `
    <button type="button" id="close-pin-btn" aria-label="Close">${icon('close')}</button>
    <div class="pc-emblem">${icon('lock')}</div>
    <h2 id="pin-dialog-title"></h2>
    <p id="pc-prompt" aria-live="polite"></p>
    <div id="pc-keypad">
      <div id="pin-dots" role="img"><span></span><span></span><span></span><span></span></div>
      <div class="pc-keys">
        ${[1,2,3,4,5,6,7,8,9].map(n => `<button type="button" data-digit="${n}">${n}</button>`).join('')}
        <button type="button" id="pin-clear-btn">Clear</button>
        <button type="button" data-digit="0">0</button>
        <button type="button" id="pin-back-btn" aria-label="Backspace">${icon('erase')}</button>
      </div>
    </div>
    <div id="pc-confirm-reset" class="pc-pair" hidden>
      <button type="button" id="pc-cancel">Cancel</button>
      <button type="button" id="pc-reset">Reset</button>
    </div>`;

  const form = byId('pc-settings');
  const limit = byId('input-limit-gb');
  const yellow = byId('input-warn-yellow');
  const orange = byId('input-warn-orange');
  const feedback = byId('parent-feedback');
  let feedbackTimer;

  function notify(message) {
    clearTimeout(feedbackTimer);
    feedback.textContent = message;
    feedbackTimer = setTimeout(() => { feedback.textContent = ''; }, 2600);
  }

  function dataSize(bytes) {
    if (bytes >= GB) return `${Number((bytes / GB).toFixed(2))} GB`;
    if (bytes >= 1024 ** 2) return `${Number((bytes / 1024 ** 2).toFixed(1))} MB`;
    if (bytes >= 1024) return `${Math.round(bytes / 1024)} KB`;
    return `${Math.round(bytes)} B`;
  }

  // Periodic updates only touch live readings. The form belongs to the editing session.
  window.renderParent = state => {
    if (parent.hidden) return;
    const { usedBytes, limitGB, percent, bonusPct, tempUntil, locked, yellow, orange } = state;
    const minutes = Math.ceil((tempUntil - Date.now()) / 60000);
    const summary = byId('pc-summary');
    summary.dataset.level = locked ? 'locked' : percent >= orange ? 'orange' : percent >= yellow ? 'yellow' : 'normal';
    byId('pc-status').textContent = locked ? 'Locked' : minutes > 0 ? `${minutes} min left` : 'Unlocked';
    byId('pc-used').textContent = dataSize(usedBytes);
    byId('pc-total').textContent = `of ${dataSize(limitGB * GB * (1 + bonusPct / 100))}`;
    byId('pc-percent').textContent = `${Math.floor(percent)}%`;
    byId('pc-fill').style.width = `${percent}%`;
    byId('pc-bonus').textContent = bonusPct > 0
      ? `Added today: +${bonusPct}% (${dataSize(limitGB * GB * bonusPct / 100)})`
      : 'Add a percentage of the daily limit for today.';
    byId('pc-temp').textContent = minutes > 0
      ? `Unlocked for ${minutes} more min. Choose a new duration below.`
      : 'Allow access even when the limit is reached.';
    byId('pc-end-unlock').hidden = minutes <= 0;
  };

  function refresh(message) {
    usage.refresh();
    window.renderParent(usage.read());
    notify(message);
  }

  function clearError() {
    byId('pc-error').textContent = '';
    for (const input of [limit, yellow, orange]) input.removeAttribute('aria-invalid');
  }

  function showError(input, message) {
    byId('pc-error').textContent = message;
    input.setAttribute('aria-invalid', 'true');
    input.focus();
  }

  // Accept Persian and Arabic digits as well as Latin digits from the Android keyboard.
  function normalize(value) {
    return value.trim().replace(/[۰-۹٠-٩]/g, digit => digit.charCodeAt(0) & 15).replace(/[,٫]/g, '.');
  }

  form.addEventListener('input', clearError);
  form.addEventListener('submit', event => {
    event.preventDefault();
    clearError();
    const gb = normalize(limit.value);
    const y = normalize(yellow.value);
    const o = normalize(orange.value);
    if (!/^\d*\.?\d+$/.test(gb) || Number(gb) < 0.01 || Number(gb) > 100) {
      return showError(limit, 'Enter a daily limit from 0.01 to 100 GB.');
    }
    if (!/^\d+$/.test(y) || Number(y) < 1 || Number(y) > 98) {
      return showError(yellow, 'Enter a whole number from 1 to 98 for yellow.');
    }
    if (!/^\d+$/.test(o) || Number(o) > 99 || Number(o) <= Number(y)) {
      return showError(orange, 'Orange must be a whole number above yellow and below 100.');
    }
    usage.save({ limitGB: Number(gb), yellow: Number(y), orange: Number(o) });
    document.activeElement.blur();
    refresh('Settings saved');
  });

  for (const button of parent.querySelectorAll('[data-bonus]')) {
    button.addEventListener('click', () => {
      const extra = Number(button.dataset.bonus);
      usage.save({ bonusPct: usage.read().bonusPct + extra });
      refresh(`Added ${extra}% of the daily limit`);
    });
  }
  for (const button of parent.querySelectorAll('[data-temp]')) {
    button.addEventListener('click', () => {
      const minutes = Number(button.dataset.temp);
      usage.save({ tempUntil: Date.now() + minutes * 60000 });
      refresh(`Unlocked for ${minutes} minutes`);
    });
  }
  byId('pc-end-unlock').addEventListener('click', () => {
    usage.save({ tempUntil: 0 });
    refresh('Temporary unlock ended');
  });

  let mode;
  let pin = '';
  let newPin = '';
  const dots = byId('pin-dots');
  const prompt = byId('pc-prompt');
  const instructions = {
    enter: ['Parent PIN', 'Enter your 4-digit PIN to continue.'],
    change: ['New parent PIN', 'Choose a new 4-digit PIN.'],
    confirm: ['Confirm PIN', 'Enter your new PIN again.'],
    reset: ['Reset usage?', 'This clears today’s usage and bonus data. The next reset is still at midnight in Tehran.']
  };

  function updateDots() {
    Array.from(dots.children).forEach((dot, index) => dot.classList.toggle('filled', index < pin.length));
    dots.setAttribute('aria-label', `${pin.length} of 4 digits entered`);
  }

  function setMode(next, error) {
    mode = next;
    pin = '';
    if (mode !== 'confirm') newPin = '';
    updateDots();
    dialog.dataset.mode = mode;
    byId('pin-dialog-title').textContent = instructions[mode][0];
    prompt.textContent = error || instructions[mode][1];
    prompt.classList.toggle('pc-invalid', Boolean(error));
    byId('pc-keypad').hidden = mode === 'reset';
    byId('pc-confirm-reset').hidden = mode !== 'reset';
    if (!dialog.open) dialog.showModal();
  }

  function closeDialog() {
    pin = newPin = '';
    updateDots();
    dialog.close();
  }

  function enterDigit(digit) {
    if (mode === 'reset') return;
    pin += digit;
    prompt.classList.remove('pc-invalid');
    prompt.textContent = instructions[mode][1];
    updateDots();
    if (pin.length < 4) return;

    if (mode === 'enter') {
      if (!usage.checkPin(pin)) return setMode('enter', 'Incorrect PIN. Try again.');
      closeDialog();
      const state = usage.read();
      limit.value = state.limitGB;
      yellow.value = state.yellow;
      orange.value = state.orange;
      clearError();
      child.hidden = true;
      parent.hidden = false;
      parent.scrollTop = 0;
      window.renderParent(state);
      byId('back-to-child-btn').focus();
    } else if (mode === 'change') {
      newPin = pin;
      setMode('confirm');
    } else {
      if (pin !== newPin) return setMode('change', 'PINs didn’t match. Choose a new PIN.');
      usage.save({ parentPin: newPin });
      closeDialog();
      refresh('Parent PIN changed');
    }
  }

  openPin.addEventListener('click', () => {
    if (parent.hidden && !dialog.open) setMode('enter');
  });
  byId('pc-change-pin').addEventListener('click', () => setMode('change'));
  byId('reset-usage-btn').addEventListener('click', () => setMode('reset'));
  byId('pc-reset').addEventListener('click', () => {
    closeDialog();
    usage.reset();
    refresh('Usage reset');
  });
  byId('pc-cancel').addEventListener('click', closeDialog);
  byId('close-pin-btn').addEventListener('click', closeDialog);
  dialog.addEventListener('cancel', event => {
    event.preventDefault();
    closeDialog();
  });
  for (const key of dialog.querySelectorAll('[data-digit]')) {
    key.addEventListener('click', () => enterDigit(key.dataset.digit));
  }
  byId('pin-clear-btn').addEventListener('click', () => setMode(mode));
  byId('pin-back-btn').addEventListener('click', () => {
    pin = pin.slice(0, -1);
    updateDots();
  });
  dialog.addEventListener('keydown', event => {
    if (mode === 'reset' || event.ctrlKey || event.altKey || event.metaKey) return;
    const key = normalize(event.key);
    if (/^\d$/.test(key)) {
      event.preventDefault();
      if (!event.repeat) enterDigit(key);
    } else if (key === 'Backspace') {
      event.preventDefault();
      byId('pin-back-btn').click();
    }
  });

  window.parentBack = () => {
    if (dialog.open) {
      closeDialog();
      return true;
    }
    if (parent.hidden) return false;
    feedback.textContent = '';
    parent.hidden = true;
    child.hidden = false;
    usage.refresh();
    openPin.focus();
    return true;
  };
  byId('back-to-child-btn').addEventListener('click', window.parentBack);
})();
