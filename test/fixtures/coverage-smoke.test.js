import { exercised } from './coverage-smoke-source.js';

describe('WTR coverage smoke fixture', () => {
  it('collects browser coverage for the test file', () => {
    if (exercised(true) !== 'covered') throw new Error('Expected the covered branch');
  });
});