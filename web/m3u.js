// Analyse d'une playlist M3U / M3U8 étendue (#EXTM3U / #EXTINF).
// Retourne une liste d'objets { name, url, logo, group, id }.
function parseM3U(text) {
  const lines = text.split(/\r?\n/);
  const channels = [];
  let current = null;

  for (const raw of lines) {
    const line = raw.trim();
    if (!line) continue;

    if (line.startsWith('#EXTINF')) {
      // Exemple : #EXTINF:-1 tvg-id="x" tvg-logo="http://…" group-title="News",Nom de la chaîne
      const attrs = {};
      const re = /([\w-]+)="([^"]*)"/g;
      let m;
      while ((m = re.exec(line)) !== null) attrs[m[1].toLowerCase()] = m[2];
      const comma = line.lastIndexOf(',');
      const name = comma >= 0 ? line.slice(comma + 1).trim() : '';
      current = {
        name: name || attrs['tvg-name'] || 'Sans nom',
        logo: attrs['tvg-logo'] || '',
        group: (attrs['group-title'] || 'Autres').split(';')[0].trim() || 'Autres',
        id: attrs['tvg-id'] || '',
      };
    } else if (line.startsWith('#')) {
      // Autres directives (#EXTVLCOPT, #EXTGRP…) : ignorées sauf #EXTGRP
      if (current && line.startsWith('#EXTGRP:')) current.group = line.slice(8).trim() || current.group;
    } else if (current) {
      current.url = line;
      channels.push(current);
      current = null;
    }
  }
  return channels;
}

if (typeof module !== 'undefined') module.exports = { parseM3U };
