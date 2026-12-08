describe('WTR IDE browser launcher second file', () => {
  it('runs after the first browser session completes', () => {
    document.body.innerHTML = '<main id="ide-launcher-second-fixture">Second WTR session</main>';
    if (document.querySelector('#ide-launcher-second-fixture')?.textContent !== 'Second WTR session') {
      throw new Error('The second WTR session did not render its test page.');
    }
  });
});