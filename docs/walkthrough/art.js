// art.js — three drawn vehicle pictures (a car, a truck, a motorcycle) used where the app would show a vehicle's photo.
// Each is a side view in a 320 x 150 box.  They are drawings made for these example pages, not photos.
(() => {
  const wheel = (x, y, r) => `<circle cx="${x}" cy="${y}" r="${r}" fill="#111827"/><circle cx="${x}" cy="${y}" r="${r * .62}" fill="#cbd5e1"/><circle cx="${x}" cy="${y}" r="${r * .22}" fill="#475569"/>` +
    [0, 72, 144, 216, 288].map(a => `<path d="M${x} ${y}L${x + Math.cos(a * Math.PI / 180) * r * .6} ${y + Math.sin(a * Math.PI / 180) * r * .6}" stroke="#64748b" stroke-width="2.4"/>`).join('');
  const ground = '<ellipse cx="160" cy="132" rx="140" ry="7" fill="#000" opacity=".16"/>';
  const wrap = body => `<svg viewBox="0 0 320 150" xmlns="http://www.w3.org/2000/svg" preserveAspectRatio="xMidYMax meet" aria-hidden="true">${ground}${body}</svg>`;
  const defs = (id, c1, c2) => `<defs><linearGradient id="${id}b" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="${c1}"/><stop offset="1" stop-color="${c2}"/></linearGradient><linearGradient id="${id}g" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#e0f2fe"/><stop offset="1" stop-color="#7dd3fc"/></linearGradient></defs>`;

  // A hatchback / small SUV.
  const car = wrap(defs('c', '#3b82f6', '#1d4ed8') +
    `<path d="M22 112 L26 92 Q30 80 48 76 L84 70 Q104 44 140 38 L196 38 Q226 40 242 66 L276 72 Q300 76 302 96 L302 112 Q302 118 296 118 L28 118 Q22 118 22 112Z" fill="url(#cb)"/>
     <path d="M104 68 Q118 48 144 44 L190 44 Q212 46 226 68Z" fill="url(#cg)"/><path d="M170 44 L172 68" stroke="#1d4ed8" stroke-width="4"/>
     <path d="M38 96 L300 96" stroke="#1e40af" stroke-width="2" opacity=".5"/><rect x="288" y="84" width="14" height="8" rx="3" fill="#fde68a"/><rect x="21" y="88" width="10" height="9" rx="3" fill="#ef4444"/>
     <path d="M62 118 a30 30 0 0 1 60 0Z M200 118 a30 30 0 0 1 60 0Z" fill="#0f172a"/>${wheel(92, 116, 22)}${wheel(230, 116, 22)}`);

  // A pickup truck.
  const truck = wrap(defs('t', '#475569', '#1f2937') +
    `<path d="M14 112 L14 78 Q14 72 20 72 L136 72 L150 40 Q154 34 162 34 L214 34 Q230 36 238 56 L250 74 L296 80 Q306 82 306 94 L306 112 Q306 118 300 118 L20 118 Q14 118 14 112Z" fill="url(#tb)"/>
     <path d="M158 40 L214 40 Q226 42 232 58 L244 74 L152 74Z" fill="url(#tg)"/><path d="M196 40 L198 74" stroke="#1f2937" stroke-width="4"/>
     <path d="M14 80 L140 80" stroke="#ea580c" stroke-width="5"/><rect x="294" y="86" width="12" height="9" rx="3" fill="#fde68a"/><rect x="13" y="84" width="8" height="12" rx="2" fill="#ef4444"/>
     <path d="M52 118 a30 30 0 0 1 60 0Z M214 118 a30 30 0 0 1 60 0Z" fill="#0f172a"/>${wheel(82, 116, 23)}${wheel(244, 116, 23)}`);

  // A motorcycle.
  const bike = wrap(
    `${wheel(80, 104, 28)}${wheel(246, 104, 28)}
     <path d="M80 104 L126 66 L196 66 L246 104 M126 66 L150 104 L196 66" fill="none" stroke="#334155" stroke-width="6" stroke-linecap="round" stroke-linejoin="round"/>
     <path d="M214 56 L246 104" stroke="#94a3b8" stroke-width="6" stroke-linecap="round"/><path d="M204 50 L226 46" stroke="#111827" stroke-width="6" stroke-linecap="round"/>
     <path d="M118 62 Q132 40 168 44 L192 52 Q198 62 188 68 L128 70Z" fill="#16a34a"/><path d="M104 66 Q112 56 128 58 L150 62 L146 70 L104 72Z" fill="#111827"/>
     <rect x="136" y="84" width="40" height="26" rx="8" fill="#475569"/><path d="M60 78 L108 74 L100 84 L56 86Z" fill="#16a34a"/><circle cx="224" cy="62" r="8" fill="#fde68a"/>
     <path d="M96 100 L142 108" stroke="#94a3b8" stroke-width="5" stroke-linecap="round"/>`);

  window.ART = { car, truck, bike };
})();
