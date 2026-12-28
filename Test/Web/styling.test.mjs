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
