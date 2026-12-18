import {readMusicTags} from './audioChapters.js';
import {playMusicQueue} from './audioPlayer.js?v=3';

const cache = new WeakMap();

export async function loadMusicDetails(entry) {
  if (!cache.has(entry.file)) cache.set(entry.file, readMusicTags(entry.file));
  const tags = await cache.get(entry.file);
  return { ...fallback(entry), ...tags };
}

export function fallback(entry) {
  return {
    id: entry.id,
    title: entry.name.replace(/\.[^.]+$/, ''),
    artist: 'Unknown artist',
    album: 'Unknown album',
    albumArtist: '',
    folder: entry.relativePath?.split('/').slice(0,-1).join('/') || 'Imported files',
  };
}

export function startMusic(entries, selected, details = new Map()) {
  const tracks = entries.map((entry) => {
    const info = details.get(entry.id) || fallback(entry);
    return { localId: entry.id, title: info.title, subtitle: info.artist, album: info.album, route:'#/music', sourceFile:entry.file, kind:'music', isLive:false };
  });
  playMusicQueue(tracks, Math.max(0, entries.findIndex((entry) => entry.id === selected)));
}
