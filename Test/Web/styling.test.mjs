import {test} from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
const asset = path => readFileSync(new URL(path, import.meta.url));
test('Web entry uses the unchanged desktop artwork and keeps original main navigation', () => {
    const html = asset('../../src/Web/static/index.html').toString();
    const original = asset('../../src/View/start-artwork.jpg');
    const embedded = html.match(/src="data:image\/jpeg;base64,([^"]+)"/);
    assert.ok(embedded);
    assert.deepEqual(Buffer.from(embedded[1], 'base64'), original);
    for (const screen of ['lobby','profile','practice','tutorial','tournament','report'])
        assert.ok(html.includes('data-screen="' + screen + '"'));
    for (const id of ['main','screen','access-button','access-close','access-settings','app-message'])
        assert.ok(html.includes('id="' + id + '"'));
});

test('enabled form actions preserve high contrast foreground, background and border when hovered', () => {
    const css = asset('../../src/Web/static/styles.css').toString();
    const rules = [...css.replace(/\/\*[\s\S]*?\*\//g, '').matchAll(/([^{}]+)\{([^{}]*)\}/g)];
    const form = ':where(.lobby-config,.lobby-join,.extras-section,.learning-card) button[type=submit]:enabled';
    const ruleFor = selector => rules.filter(([, selectors]) => selectors.trim().split(/,(?![^()]*\))/)
        .some(candidate => candidate.trim() === selector)).at(-1)?.[2] ?? '';
    const declarations = rule => Object.fromEntries(rule.split(';').map(part => part.trim())
        .filter(Boolean).map(part => part.split(/:\s*/, 2)));

    // The more specific high-contrast rule must set all three colors together,
    // rather than inheriting white text while taking the normal gold hover fill.
    for (const suffix of ['', ':hover']) {
        const rule = declarations(ruleFor('[data-high-contrast=true] ' + form + suffix));
        assert.equal(rule.background, 'black');
        assert.equal(rule.color, 'white');
        assert.equal(rule.border, '2px solid white');
    }
    // Normal mode still uses the approved gold hover token.
    assert.equal(declarations(ruleFor(':root'))['--action-hover'], '#ffe1aa');
    assert.equal(declarations(ruleFor(form + ':hover')).background, 'var(--action-hover)');
    assert.equal(declarations(ruleFor('[data-high-contrast=true]'))['--action-hover'], 'black');
});
