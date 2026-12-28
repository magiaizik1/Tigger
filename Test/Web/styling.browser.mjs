// Optional real-browser CSS regression. Run with Node + Playwright Chromium:
//   node Test/Web/styling.browser.mjs
// This tests a controlled form fixture, not a full live-game acceptance run.
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {createRequire} from 'node:module';
const {chromium} = createRequire(import.meta.url)('playwright');
const read = name => readFileSync(new URL('../../src/Web/static/' + name, import.meta.url), 'utf8');
const css = read('styles.css');
// accessibility.js installs these scoped rules after styles.css at runtime.
const accessCss = read('accessibility.js').match(/const CSS = `([\s\S]*?)`;/)?.[1];
assert.ok(accessCss, 'Accessibility stylesheet is present');
const forms = ['lobby-config', 'lobby-join', 'extras-section', 'learning-card'];
const fixture = `<!doctype html><meta name="viewport" content="width=device-width, initial-scale=1">
<div class="app" data-high-contrast="false"><main id="main"><section id="screen" data-tigger-access
data-high-contrast="false" data-reduced-motion="true">
${forms.map(name => `<form class="${name}"><label>Choose an option<input value="Option"></label>
<button type="submit">Submit ${name}</button><button type="submit" disabled>Unavailable</button></form>`).join('')}
<div class="game-actions"><button class="game-primary-action">Roll the dice</button></div>
</section></main></div>`;
const browser = await chromium.launch({headless:true,
    ...(process.env.TIGGER_CHROMIUM_PATH ? {executablePath: process.env.TIGGER_CHROMIUM_PATH} : {})});
try {
    const page = await browser.newPage({reducedMotion:'reduce'});
    await page.setContent(fixture);
    await page.addStyleTag({content:css});
    await page.addStyleTag({content:accessCss});
    const colors = async button => button.evaluate(node => {
        const style = getComputedStyle(node);
        return [style.color, style.backgroundColor, style.borderTopColor];
    });
    const black = 'rgb(0, 0, 0)', white = 'rgb(255, 255, 255)';
    const expected = [white, black, white];
    for (const width of [320, 390, 1024, 1280]) {
        await page.setViewportSize({width, height:900});
        for (const scale of [100, 200]) {
            await page.locator('#screen').evaluate((node, value) =>
                node.style.setProperty('--tigger-text-size', value + '%'), scale);
            for (const contrast of [false, true]) {
                await page.locator('.app').evaluate((node, value) => node.dataset.highContrast = String(value), contrast);
                await page.locator('#screen').evaluate((node, value) => node.dataset.highContrast = String(value), contrast);
                for (const name of forms) {
                    const form = page.locator('.' + name);
                    const submit = form.locator('button[type=submit]:enabled');
                    const disabled = form.locator('button:disabled');
                    await page.mouse.move(0, 0);
                    if (contrast) assert.deepEqual(await colors(submit), expected);
                    await submit.hover();
                    if (contrast) assert.deepEqual(await colors(submit), expected,
                        `${name}: high-contrast hover at ${width}px / ${scale}%`);
                    else assert.equal((await colors(submit))[1], 'rgb(255, 225, 170)', 'Normal hover stays gold');
                    assert.ok(await disabled.isDisabled());
                    // Tab from the form's text field must reach the enabled submit.
                    await form.locator('input').focus();
                    await page.keyboard.press('Tab');
                    assert.ok(await submit.evaluate(node => node === document.activeElement &&
                        getComputedStyle(node).outlineStyle !== 'none' &&
                        parseFloat(getComputedStyle(node).outlineWidth) > 0), 'Visible keyboard focus');
                }
                assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
                    `Form fixture overflows at ${width}px / ${scale}%`);
            }
        }
    }
    console.log('PASS: form hover, disabled controls, keyboard focus, 4 widths and 2 text sizes in Chromium');
} finally {
    await browser.close();
}
