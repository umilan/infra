const { chromium } = require('playwright');
(async () => {
  const dir = '/home/user/infra/android/docs/mockups/';
  const jobs = [
    { f: 'controller.html', w: 1280, h: 720, out: 'shot-controller.png' },
    { f: 'projector.html',  w: 1280, h: 720, out: 'shot-projector.png' },
    { f: 'calibrate.html',  w: 1280, h: 720, out: 'shot-calibrate.png' },
    { f: 'roles.html',      w: 760,  h: 1280, out: 'shot-roles.png' },
  ];
  const browser = await chromium.launch();
  for (const j of jobs) {
    const page = await browser.newPage({ viewport: { width: j.w, height: j.h }, deviceScaleFactor: 2 });
    await page.goto('file://' + dir + j.f);
    await page.waitForTimeout(150);
    await page.screenshot({ path: dir + j.out });
    await page.close();
    console.log('rendered', j.out);
  }
  await browser.close();
})();
