import {readMusicTags} from './audioChapters.js';
import { getState } from '../state.js?v=26';
import {playMusicQueue} from './audioPlayer.js?v=3';

const cache = new WeakMap();

export async function loadMusicDetails(entry) {
  if (entry.file && !cache.has(entry.file)) cache.set(entry.file, readMusicTags(entry.file));
  const tags = entry.file ? await cache.get(entry.file) : {};
  return { ...fallback(entry), ...tags, ...getState().musicTrackDetails?.[entry.id] };
}

export function fallback(entry) {
  return {
    id: entry.id,
    title: entry.streamUrl ? entry.name : entry.name.replace(/\.[^.]+$/, ''),
    artist: 'Unknown artist',
    album: 'Unknown album',
    albumArtist: '',
    folder: entry.relativePath?.split('/').slice(0,-1).join('/') || (entry.streamUrl ? 'Streams' : 'Imported files'),
  };
}

export function startMusic(entries, selected, details = new Map()) {
  const tracks = entries.map((entry) => {
    const info = details.get(entry.id) || fallback(entry);
    return { localId: entry.id, title: info.title, subtitle: info.artist, album: info.album, route:'#/music', sourceFile:entry.file, streamUrl:entry.streamUrl, kind:'music', isLive:false };
  });
  playMusicQueue(tracks, Math.max(0, entries.findIndex((entry) => entry.id === selected)));
}
