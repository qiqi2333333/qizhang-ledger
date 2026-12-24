'use strict';
/**
 * Unified modal animation, matched to the native 「问题诊断」 dialog window animations:
 * - Enter: center scale .9 -> 1 (220ms, quintic deceleration) + alpha 0 -> 1 (150ms, cubic deceleration)
 * - Exit:  center scale 1 -> .9 (220ms) + alpha 1 -> 0 (150ms)
 * Honors the system animator duration scale via QizhangMotion.
 */
window.QizhangModal = (() => {
  const easeScale = 'cubic-bezier(.22,1,.36,1)';
  const easeAlpha = 'cubic-bezier(.215,.61,.355,1)';

  function reduced() {
    if (window.QizhangMotion) return QizhangMotion.reduced();
    return document.documentElement.classList.contains('motion-reduced') ||
      (window.matchMedia && matchMedia('(prefers-reduced-motion: reduce)').matches);
  }
  function ms(value) {
    return window.QizhangMotion ? Math.max(1, QizhangMotion.duration(value)) : value;
  }
  function clear(panel) {
    if (!panel) return;
    if (panel._modalExitTimer) { clearTimeout(panel._modalExitTimer); panel._modalExitTimer = null; }
    (panel._modalAnims || []).forEach(a => { try { a.cancel(); } catch (_) {} });
    panel._modalAnims = [];
    panel._modalExiting = false;
  }
  function enter(panel, opts = {}) {
    if (!panel) return;
    clear(panel);
    const epoch = (panel._modalEpoch || 0) + 1;
    panel._modalEpoch = epoch;
    if (reduced() || typeof panel.animate !== 'function') return;
    const anims = [];
    anims.push(panel.animate(
      [{ transform: 'scale(.9)' }, { transform: 'scale(1)' }],
      { duration: ms(220), easing: easeScale }
    ));
    anims.push(panel.animate(
      [{ opacity: 0 }, { opacity: 1 }],
      { duration: ms(150), easing: easeAlpha }
    ));
    if (opts.backdrop !== false) {
      if (panel.tagName === 'DIALOG') {
        try {
          anims.push(panel.animate(
            [{ opacity: 0 }, { opacity: 1 }],
            { duration: ms(150), easing: easeAlpha, pseudoElement: '::backdrop' }
          ));
        } catch (_) {}
      } else if (opts.shade) {
        anims.push(opts.shade.animate(
          [{ opacity: 0 }, { opacity: 1 }],
          { duration: ms(150), easing: easeAlpha }
        ));
      }
    }
    panel._modalAnims = anims;
    Promise.allSettled(anims.map(a => a.finished)).then(() => {
      if (panel._modalEpoch === epoch && !panel._modalExiting) panel._modalAnims = [];
    });
  }
  function exit(panel, done, opts = {}) {
    if (!panel) { if (done) done(); return; }
    if (panel._modalExiting) return;
    clear(panel);
    const epoch = (panel._modalEpoch || 0) + 1;
    panel._modalEpoch = epoch;
    panel._modalExiting = true;
    if (reduced() || typeof panel.animate !== 'function') {
      panel._modalExiting = false;
      if (done) done();
      return;
    }
    const anims = [];
    anims.push(panel.animate(
      [{ transform: 'scale(1)' }, { transform: 'scale(.9)' }],
      { duration: ms(220), easing: easeScale, fill: 'both' }
    ));
    anims.push(panel.animate(
      [{ opacity: 1 }, { opacity: 0 }],
      { duration: ms(150), easing: easeAlpha, fill: 'both' }
    ));
    if (opts.backdrop !== false) {
      if (panel.tagName === 'DIALOG') {
        try {
          anims.push(panel.animate(
            [{ opacity: 1 }, { opacity: 0 }],
            { duration: ms(150), easing: easeAlpha, fill: 'both', pseudoElement: '::backdrop' }
          ));
        } catch (_) {}
      } else if (opts.shade) {
        anims.push(opts.shade.animate(
          [{ opacity: Number(getComputedStyle(opts.shade).opacity) || 1 }, { opacity: 0 }],
          { duration: ms(150), easing: easeAlpha, fill: 'both' }
        ));
      }
    }
    panel._modalAnims = anims;
    panel._modalExitTimer = setTimeout(() => {
      panel._modalExitTimer = null;
      if (panel._modalEpoch !== epoch) return;
      try {
        if (done) done();
      } finally {
        anims.forEach(a => { try { a.cancel(); } catch (_) {} });
        if (panel._modalEpoch === epoch) {
          panel._modalAnims = [];
          panel._modalExiting = false;
        }
      }
    }, ms(220));
  }
  return { enter, exit, reduced, clear };
})();
