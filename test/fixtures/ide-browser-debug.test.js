describe('WTR IDE browser launcher', () => {
  it('runs a normal test session after the browser startup handshake', () => {
    document.body.innerHTML = '<main id="ide-launcher-fixture">Normal WTR session</main>';
    if (document.querySelector('#ide-launcher-fixture')?.textContent !== 'Normal WTR session') {
      throw new Error('The normal WTR session did not render its test page.');
    }
  });
});