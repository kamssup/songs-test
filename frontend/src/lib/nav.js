let nav = (p) => { window.location.assign(p); };
export const setNavigate = (f) => { nav = f; };
export const go = (p) => nav(p);

// Detail pages belong to the library; the personal pages (opened from the account button) share one section.
export function primarySection(pathname) {
  if (/^\/(library|songs|liked|album|artist|playlist|genre)(\/|$)/.test(pathname)) return '/library';
  if (/^\/(account|settings|stats|wrapped|activity|contribute|admin)(\/|$)/.test(pathname)) return '/account';
  return pathname;
}
