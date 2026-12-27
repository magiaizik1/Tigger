// Keep this list in sync with OnlineServer.STATIC. No user-provided path segments.
const sources = new Map([
    ['default', '/avatars/default.png'], ['tiger', '/avatars/tiger.png'],
    ['fox', '/avatars/fox.png'], ['owl', '/avatars/owl.png'],
    ['panda', '/avatars/panda.png'], ['rabbit', '/avatars/rabbit.png'],
    ['koala', '/avatars/koala.png'], ['cat', '/avatars/cat.png']
]);

export const avatarIds = Object.freeze([...sources.keys()]);
export const avatarId = id => sources.has(id) ? id : 'default';

// A neighbouring name makes the illustration decorative. Pass alt when used alone.
export function avatarImage(doc, id, size = 48, alt = '') {
    const img = doc.createElement('img');
    img.className = 'player-avatar';
    img.width = img.height = size;
    img.alt = alt;
    if (!alt) img.setAttribute('aria-hidden', 'true');
    let current = avatarId(id);
    img.addEventListener('error', () => {
        if (current === 'default') {
            img.hidden = !alt;
            return;
        }
        current = 'default';
        img.src = sources.get(current);
    });
    img.src = sources.get(current);
    return img;
}
