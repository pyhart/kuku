/* LIWOO logo: drops the pear-house mark into every .logo slot.
   (The old interactive cat logo lived here; the LIWOO mascot can get the same
   eye-follow treatment later from a layered asset.) */
(function () {
  const SRC = '/assets/liwoo-logo.webp';

  function fill(host) {
    if (host.querySelector('img.liwoo-mark')) return;
    const img = document.createElement('img');
    img.className = 'liwoo-mark';
    img.src = SRC;
    img.alt = 'LIWOO';
    img.decoding = 'async';
    img.style.cssText = 'width:100%;height:100%;object-fit:contain;display:block';
    host.textContent = '';
    host.appendChild(img);
  }

  window.initRyan = function () {
    document.querySelectorAll('.logo').forEach(fill);
  };
  window.initRyan._tick = function () {};   // no-op: kept so older test hooks don't throw
  initRyan();
})();
