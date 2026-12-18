import { createStore, useStore } from './store';
import { post, del } from './api';
import { toast, toastError, authStore } from './stores';

// Optimistic like overrides: id -> boolean. Wins over track.liked.
export const likesStore = createStore({ map: {} });
let userId = authStore.get().user?.id;
authStore.subscribe(() => {
  const next = authStore.get().user?.id;
  if (next !== userId) { userId = next; likesStore.set({ map: {} }); }
});
export function isLiked(track, map = likesStore.get().map) {
  if (!track) return false;
  return track.id in map ? map[track.id] : !!track.liked;
}
export function useLiked(track) {
  return useStore(likesStore, (s) => (track ? (track.id in s.map ? s.map[track.id] : !!track.liked) : false));
}
export async function toggleLike(track) {
  const want = !isLiked(track);
  const owner = userId;
  likesStore.set((s) => ({ map: { ...s.map, [track.id]: want } }));
  try {
    if (want) await post(`/api/tracks/${track.id}/like`); else await del(`/api/tracks/${track.id}/like`);
    if (owner !== userId) return;
    window.dispatchEvent(new CustomEvent('gs:likes'));
    toast(want ? 'Added to Liked Songs' : 'Removed from Liked Songs');
  } catch (e) {
    if (owner !== userId) return;
    likesStore.set((s) => ({ map: { ...s.map, [track.id]: !want } }));
    toastError(e);
  }
}
