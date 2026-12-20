import React, { useEffect, useRef, useState } from 'react';
import Modal from './Modal';

/**
 * Pick the square of a photo to use as a profile picture: drag the photo, zoom with the slider (or the mouse wheel).
 * onSave gets the file and the square as fractions: x and size of the photo's width, y of its height.
 */
export default function AvatarCrop({ file, onSave, onClose, busy }) {
  const [url, setUrl] = useState(null);
  const [img, setImg] = useState(null);           // natural width/height
  const [zoom, setZoom] = useState(1);            // 1 = the photo's short side fills the circle
  const [off, setOff] = useState({ x: 0, y: 0 }); // the photo's centre offset from the frame's centre, in frame pixels
  const drag = useRef(null);
  const BOX = 280;
  useEffect(() => { const u = URL.createObjectURL(file); setUrl(u); return () => URL.revokeObjectURL(u); }, [file]);
  // the photo as drawn: its short side is BOX * zoom pixels
  const scale = img ? (BOX * zoom) / Math.min(img.w, img.h) : 1;
  const dw = img ? img.w * scale : BOX;
  const dh = img ? img.h * scale : BOX;
  const clamp = (o, z = zoom) => {
    if (!img) return o;
    const s = (BOX * z) / Math.min(img.w, img.h);
    const mx = Math.max(0, (img.w * s - BOX) / 2);
    const my = Math.max(0, (img.h * s - BOX) / 2);
    return { x: Math.min(mx, Math.max(-mx, o.x)), y: Math.min(my, Math.max(-my, o.y)) };
  };
  const setZ = (z) => { const nz = Math.min(4, Math.max(1, z)); setZoom(nz); setOff((o) => clamp(o, nz)); };
  const down = (e) => { drag.current = { x: e.clientX, y: e.clientY, o: off }; e.currentTarget.setPointerCapture(e.pointerId); };
  const move = (e) => { const d = drag.current; if (d) setOff(clamp({ x: d.o.x + e.clientX - d.x, y: d.o.y + e.clientY - d.y })); };
  const up = () => { drag.current = null; };
  const key = (e) => {
    const step = e.shiftKey ? 30 : 10;
    const m = { ArrowLeft: [step, 0], ArrowRight: [-step, 0], ArrowUp: [0, step], ArrowDown: [0, -step] }[e.key];
    if (m) { e.preventDefault(); setOff((o) => clamp({ x: o.x + m[0], y: o.y + m[1] })); }
    if (e.key === '+' || e.key === '=') setZ(zoom + 0.1);
    if (e.key === '-') setZ(zoom - 0.1);
  };
  const save = () => {
    if (!img) return;
    // the frame's top-left corner in photo pixels
    const left = (dw / 2 - off.x - BOX / 2) / scale;
    const top = (dh / 2 - off.y - BOX / 2) / scale;
    const side = BOX / scale;
    onSave(file, { x: left / img.w, y: top / img.h, size: side / img.w });
  };
  return (
    <Modal title="Choose your profile picture" onClose={onClose} footer={<>
      <button className="btn" onClick={onClose}>Cancel</button>
      <button className="btn btn-primary" onClick={save} disabled={!img || busy} data-testid="avatar-crop-save">{busy ? 'Saving…' : 'Save picture'}</button>
    </>}>
      <p className="muted small" style={{ marginTop: 0 }}>Drag the photo to place it in the circle, and zoom to fit.</p>
      <div className="crop-box" style={{ width: BOX, height: BOX }} onPointerDown={down} onPointerMove={move} onPointerUp={up} onPointerCancel={up}
        onWheel={(e) => setZ(zoom - e.deltaY / 600)} tabIndex={0} onKeyDown={key} role="application"
        aria-label="Photo position. Use the arrow keys to move it and plus or minus to zoom." data-testid="avatar-crop">
        {url && <img src={url} alt="" draggable={false} onLoad={(e) => setImg({ w: e.currentTarget.naturalWidth, h: e.currentTarget.naturalHeight })}
          style={{ width: dw, height: dh, transform: `translate(calc(-50% + ${off.x}px), calc(-50% + ${off.y}px))` }} />}
        <span className="crop-ring" aria-hidden="true" />
      </div>
      <label className="field" style={{ marginTop: 14 }}>Zoom
        <input type="range" className="range" min={1} max={4} step={0.01} value={zoom} onChange={(e) => setZ(Number(e.target.value))}
          style={{ '--p': `${((zoom - 1) / 3) * 100}%` }} data-testid="avatar-zoom" />
      </label>
    </Modal>
  );
}
