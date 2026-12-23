import { getState, updateState } from '../state.js?v=26';

export function savedStations() {
  return getState().savedRadioStations || [];
}

export function isStationSaved(station) {
  return savedStations().some((item) => item.streamUrl === station.streamUrl);
}

export function toggleSavedStation(station) {
  const saved = !isStationSaved(station);
  updateState((state) => {
    state.savedRadioStations = saved
      ? [...savedStations(), station]
      : savedStations().filter((item) => item.streamUrl !== station.streamUrl);
  });
  return saved;
}

export async function searchStationDirectory(query, signal) {
  const endpoint = new URL('https://de1.api.radio-browser.info/json/stations/search');
  endpoint.search = new URLSearchParams({ name: query, limit: '24', hidebroken: 'true', order: 'clickcount', reverse: 'true' });
  const response = await fetch(endpoint, { signal });
  if (!response.ok) throw new Error('Radio directory returned HTTP ' + response.status);
  const stations = await response.json();
  if (!Array.isArray(stations)) throw new Error('Malformed radio directory response');
  const urls = new Set();
  return stations.flatMap((station) => {
    const streamUrl = station?.url_resolved?.trim() || station?.url?.trim();
    const name = station?.name?.trim();
    if (!name || !/^https?:\/\//i.test(streamUrl || '') || urls.has(streamUrl)) return [];
    urls.add(streamUrl);
    const imageUrl = /^https?:\/\//i.test(station.favicon || '') ? station.favicon : '';
    return [{ id: station.stationuuid, name, streamUrl, imageUrl, country: station.country,
      genre: station.tags?.split(',')[0]?.trim() || 'Live Radio', tagline: station.tags?.split(',').slice(0, 3).join(' · ') }];
  });
}

export function stationTrackFeed(station) {
  const stream = URL.parse(station.streamUrl);
  if (!stream || !/^ice\d*\.somafm\.com$/i.test(stream.hostname)) return null;
  const channel = /^\/([a-z0-9]+)-\d+-[a-z0-9]+$/i.exec(stream.pathname)?.[1];
  return channel ? 'https://somafm.com/songs/' + channel + '.json' : null;
}

export async function fetchStationTrackTitle(feed, signal) {
  const response = await fetch(feed, { signal });
  if (!response.ok) return '';
  const song = (await response.json()).songs?.[0];
  const title = typeof song?.title === 'string' ? song.title.trim() : '';
  const artist = typeof song?.artist === 'string' ? song.artist.trim() : '';
  return title ? [artist, title].filter(Boolean).join(' - ') : '';
}
