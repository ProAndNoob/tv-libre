// TV Libre : lecteur IPTV web pour chaînes gratuites (playlists M3U publiques).
const $ = (id) => document.getElementById(id);
const video = $('video');
const overlay = $('overlay');

let channels = [];
let current = null;
let hls = null;

// ---------- Stockage local (favoris, dernière playlist) ----------
const store = {
  get(key, fallback) {
    try { const v = localStorage.getItem(key); return v ? JSON.parse(v) : fallback; }
    catch { return fallback; }
  },
  set(key, value) {
    try { localStorage.setItem(key, JSON.stringify(value)); } catch { /* navigation privée */ }
  },
};
let favorites = new Set(store.get('favorites', []));
const FAV_GROUP = '★ Favoris';

// ---------- Chargement de la playlist ----------
async function loadFromUrl(url) {
  setStatus('Chargement de la playlist…');
  try {
    const res = await fetch(url);
    if (!res.ok) throw new Error('HTTP ' + res.status);
    useText(await res.text());
    store.set('lastPlaylist', url);
  } catch (err) {
    setStatus('Impossible de charger la playlist (' + err.message + ').');
  }
}

function useText(text) {
  channels = parseM3U(text);
  buildCategories();
  render();
}

function buildCategories() {
  const groups = [...new Set(channels.map((c) => c.group))].sort((a, b) => a.localeCompare(b, 'fr'));
  const select = $('category');
  select.innerHTML = '<option value="">Toutes les catégories</option>' +
    `<option value="${FAV_GROUP}">${FAV_GROUP}</option>` +
    groups.map((g) => `<option value="${escapeHtml(g)}">${escapeHtml(g)}</option>`).join('');
}

// ---------- Affichage de la liste ----------
function render() {
  const q = $('search').value.trim().toLowerCase();
  const cat = $('category').value;
  const list = channels.filter((c) =>
    (!q || c.name.toLowerCase().includes(q)) &&
    (!cat || (cat === FAV_GROUP ? favorites.has(c.url) : c.group === cat)));

  setStatus(`${list.length} chaîne(s) sur ${channels.length}`);
  const ul = $('channel-list');
  ul.innerHTML = '';
  const frag = document.createDocumentFragment();
  for (const c of list.slice(0, 1000)) {
    const li = document.createElement('li');
    li.className = 'channel' + (current && current.url === c.url ? ' active' : '');
    li.tabIndex = 0;
    li.innerHTML = `
      ${c.logo ? `<img src="${escapeHtml(c.logo)}" alt="" loading="lazy" onerror="this.remove()">` : '<span class="ph">📺</span>'}
      <span class="ch-name">${escapeHtml(c.name)}</span>
      ${favorites.has(c.url) ? '<span class="star">★</span>' : ''}`;
    li.addEventListener('click', () => play(c));
    li.addEventListener('keydown', (e) => { if (e.key === 'Enter') play(c); });
    frag.appendChild(li);
  }
  ul.appendChild(frag);
}

// ---------- Lecture ----------
function play(channel) {
  current = channel;
  showOverlay('Connexion à ' + channel.name + '…');
  if (hls) { hls.destroy(); hls = null; }

  const isHls = /\.m3u8(\?|$)/i.test(channel.url) || !/\.(mp4|webm|mp3|aac)(\?|$)/i.test(channel.url);

  if (isHls && window.Hls && Hls.isSupported()) {
    hls = new Hls({ enableWorker: true, lowLatencyMode: true });
    hls.loadSource(channel.url);
    hls.attachMedia(video);
    hls.on(Hls.Events.MANIFEST_PARSED, () => video.play().catch(() => {}));
    hls.on(Hls.Events.ERROR, (_, data) => {
      if (!data.fatal) return;
      if (data.type === Hls.ErrorTypes.MEDIA_ERROR) { hls.recoverMediaError(); return; }
      showOverlay('Flux indisponible pour le moment. Essaie une autre chaîne.');
    });
  } else {
    // Safari / iOS lisent le HLS nativement ; MP4 & co. aussi.
    video.src = channel.url;
    video.play().catch(() => {});
  }

  updateNowPlaying();
  render();
}

video.addEventListener('playing', () => hideOverlay());
video.addEventListener('error', () => showOverlay('Flux indisponible pour le moment. Essaie une autre chaîne.'));

function updateNowPlaying() {
  $('np-name').textContent = current ? current.name : 'Aucune chaîne';
  $('np-group').textContent = current ? current.group : '';
  const logo = $('np-logo');
  if (current && current.logo) { logo.src = current.logo; logo.hidden = false; } else logo.hidden = true;
  const fav = $('fav-toggle');
  fav.hidden = !current;
  if (current) fav.textContent = favorites.has(current.url) ? '★' : '☆';
}

$('fav-toggle').addEventListener('click', () => {
  if (!current) return;
  favorites.has(current.url) ? favorites.delete(current.url) : favorites.add(current.url);
  store.set('favorites', [...favorites]);
  updateNowPlaying();
  render();
});

// ---------- Contrôles ----------
$('search').addEventListener('input', render);
$('category').addEventListener('change', render);

$('preset').addEventListener('change', () => {
  $('custom-url').hidden = $('preset').value !== 'custom';
});

$('playlist-form').addEventListener('submit', (e) => {
  e.preventDefault();
  const url = $('preset').value === 'custom' ? $('custom-url').value.trim() : $('preset').value;
  if (url) loadFromUrl(url);
});

$('file-input').addEventListener('change', async (e) => {
  const file = e.target.files[0];
  if (file) useText(await file.text());
});

// ---------- Utilitaires ----------
function setStatus(msg) { $('status').textContent = msg; }
function showOverlay(msg) { overlay.textContent = msg; overlay.hidden = false; }
function hideOverlay() { overlay.hidden = true; }
function escapeHtml(s) {
  return String(s).replace(/[&<>"']/g, (ch) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[ch]));
}

// ---------- Démarrage ----------
const last = store.get('lastPlaylist', null);
if (last && ![...$('preset').options].some((o) => o.value === last)) {
  $('preset').value = 'custom'; $('custom-url').hidden = false; $('custom-url').value = last;
} else if (last) {
  $('preset').value = last;
}
loadFromUrl(last || $('preset').value);
