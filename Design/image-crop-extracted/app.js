// TrimShot wireframes — tab switching + tweaks

(function(){
  const tabs = document.querySelectorAll('.tab');
  const panels = document.querySelectorAll('.panel');
  tabs.forEach(t => {
    t.addEventListener('click', () => {
      const target = t.dataset.tab;
      tabs.forEach(x => x.classList.toggle('active', x === t));
      panels.forEach(p => p.classList.toggle('active', p.dataset.tab === target));
      // scroll to top of stage
      window.scrollTo({ top: 0, behavior: 'smooth' });
    });
  });

  // roughness control: live update SVG filter scale
  const rough = document.getElementById('roughness');
  const filter = document.querySelector('#rough feDisplacementMap');
  function setRough(v){
    if (filter) filter.setAttribute('scale', String(v));
    document.documentElement.style.setProperty('--rough-scale', String(v));
  }
  if (rough){
    setRough(rough.value);
    rough.addEventListener('input', () => setRough(rough.value));
  }

  // annotation toggle
  const anno = document.getElementById('show-anno');
  if (anno){
    anno.addEventListener('change', () => {
      document.body.classList.toggle('no-anno', !anno.checked);
    });
  }

  // keyboard nav between tabs
  document.addEventListener('keydown', e => {
    if (e.target.tagName === 'INPUT' || e.target.tagName === 'TEXTAREA') return;
    if (e.key !== 'ArrowLeft' && e.key !== 'ArrowRight') return;
    const list = [...tabs];
    const idx = list.findIndex(x => x.classList.contains('active'));
    if (idx < 0) return;
    const next = e.key === 'ArrowRight' ? (idx + 1) % list.length : (idx - 1 + list.length) % list.length;
    list[next].click();
  });
})();
