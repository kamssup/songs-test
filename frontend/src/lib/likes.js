import { createStore, useStore } from './store';
import { sendOrQueue } from './outbox';
import { toast, toastError, authStore } from './stores';

// Optimistic like overrides: id -> boolean. Wins over track.liked.
export const likesStore = createStore({ map: {} });
let userId = authStore.get().user?.id;
let generation = 0;
const pending = new Map();
authStore.subscribe(() => {
  const next = authStore.get().user?.id;
  if (next !== userId) { userId = next; generation++; pending.clear(); likesStore.set({ map: {} }); }
});
export function isLiked(track, map = likesStore.get().map) {
  if (!track) return false;
  return track.id in map ? map[track.id] : !!track.liked;
}
export function useLiked(track) {
  return useStore(likesStore, (s) => (track ? (track.id in s.map ? s.map[track.id] : !!track.liked) : false));
}
export function toggleLike(track) {
  const id = track.id;
  const want = !isLiked(track);
  const owner = generation;
  // Serialize writes for each track; rapid taps must reach the server in the same order.
  let operation = pending.get(id);
  if (!operation) {
    operation = { confirmed: !want, tail: Promise.resolve(), count: 0 };
    pending.set(id, operation);
  }
  const revision = ++operation.count;
  likesStore.set((s) => ({ map: { ...s.map, [id]: want } }));
  operation.tail = operation.tail.then(async () => {
    if (owner !== generation) return;
    try {
      // offline the like is kept here and sent when the connection is back (lib/outbox)
      const r = await sendOrQueue(want ? 'POST' : 'DELETE', `/api/tracks/${id}/like`);
      operation.confirmed = want;
      if (owner === generation && revision === operation.count && !r?.queued) toast(want ? 'Added to Liked Songs' : 'Removed from Liked Songs');
    } catch (e) {
      if (owner === generation && revision === operation.count) {
        likesStore.set((s) => ({ map: { ...s.map, [id]: operation.confirmed } }));
        toastError(e);
      }
    } finally {
      if (owner === generation && revision === operation.count) {
        pending.delete(id);
        window.dispatchEvent(new CustomEvent('gs:likes'));
      }
    }
  });
  return operation.tail;
}

/** A like or unlike made on another device (the phone, another tab): shown here at once unless a tap here is still saving. */
export function applyRemoteLike(id, liked) {
  if (id == null || pending.has(id)) return;
  likesStore.set((s) => ({ map: { ...s.map, [id]: !!liked } }));
}
