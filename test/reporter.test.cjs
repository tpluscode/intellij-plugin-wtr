const assert = require('node:assert/strict');
const test = require('node:test');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { pathToFileURL } = require('node:url');

const createTeamCityReporter = require('../src/main/resources/reporter.cjs');

function createSession({ testRun = 1, testFile = 'test/example.test.js', browser = 'Chromium', testResults, errors = [] } = {}) {
  return {
    testRun,
    testFile,
    browser: { name: browser },
    testResults,
    errors,
  };
}

function runReporter(reporter, testRun, sessions, testCoverage) {
  reporter.onTestRunFinished({ testRun, sessions, testCoverage });
}

test('escapes TeamCity service-message values', () => {
  const messages = [];
  const reporter = createTeamCityReporter({ write: message => messages.push(message) });

  runReporter(reporter, 1, [createSession({ testFile: "a|b'c\n[d]" })]);

  assert.equal(messages[0], '##teamcity[testingStarted]');
  assert.ok(messages[1].startsWith("##teamcity[testSuiteStarted name='a||b|'c|n|[d|] (Chromium)'"));
  assert.equal(messages.at(-1), '##teamcity[testingFinished]');
});

test('reports nested suites, passing, failing and skipped tests', () => {
  const messages = [];
  const reporter = createTeamCityReporter({ write: message => messages.push(message) });
  const session = createSession({
    testResults: {
      name: '',
      tests: [{ name: 'passes', passed: true, skipped: false, duration: 2 }],
      suites: [{
        name: 'nested',
        tests: [
          { name: 'fails', passed: false, skipped: false, error: { message: 'bad', stack: 'stack' } },
          { name: 'skips', passed: false, skipped: true },
        ],
        suites: [],
      }],
    },
  });

  runReporter(reporter, 1, [session]);

  assert.equal(messages.some(message => message.includes('Unnamed suite')), false);
  assert.ok(messages.some(message => message.startsWith("##teamcity[testSuiteStarted name='nested'")));
  assert.ok(messages.includes("##teamcity[testFinished name='passes' duration='2']"));
  assert.ok(messages.includes("##teamcity[testFailed name='fails' message='bad' details='stack' type='AssertionError']"));
  assert.ok(messages.some(message => message.startsWith("##teamcity[testIgnored name='skips' message='Skipped'")));
  assert.ok(messages.includes("##teamcity[testSuiteFinished name='nested']"));
});

test('reports session-level errors as failed tests', () => {
  const messages = [];
  const reporter = createTeamCityReporter({ write: message => messages.push(message) });

  runReporter(reporter, 1, [createSession({ errors: [{ name: 'BrowserError', message: 'disconnected', stack: 'trace' }] })]);

  assert.ok(messages.some(message => message.startsWith("##teamcity[testStarted name='BrowserError'")));
  assert.ok(messages.includes("##teamcity[testFailed name='BrowserError' message='disconnected' details='trace' type='BrowserError']"));
});


test('reports multiple browsers and ignores stale sessions and repeated run callbacks', () => {
  const messages = [];
  const reporter = createTeamCityReporter({ write: message => messages.push(message) });
  const currentSessions = [
    createSession({ testRun: 2, browser: 'Chromium' }),
    createSession({ testRun: 2, browser: 'Firefox' }),
  ];

  runReporter(reporter, 2, [createSession({ testRun: 1 }), ...currentSessions]);
  const firstRunMessages = messages.length;
  runReporter(reporter, 2, currentSessions);
  runReporter(reporter, 3, [createSession({ testRun: 3, browser: 'Chromium' })]);

  assert.ok(messages.length > firstRunMessages);
  assert.equal(messages.filter(message => message.includes('testSuiteStarted')).length, 3);
  assert.ok(messages.some(message => message.includes('Chromium')));
  assert.ok(messages.some(message => message.includes('Firefox')));
  assert.equal(messages.some(message => message.includes('Unknown test file')), false);
});

test('reports successive watch runs without replaying stale failures', () => {
  const messages = [];
  const reporter = createTeamCityReporter({ write: message => messages.push(message) });
  const failedSession = createSession({
    testRun: 1,
    testResults: {
      name: '',
      tests: [{ name: 'recovers after a fix', passed: false, skipped: false, error: { message: 'initial failure' } }],
      suites: [],
    },
  });
  const passingSession = createSession({
    testRun: 2,
    testResults: {
      name: '',
      tests: [{ name: 'recovers after a fix', passed: true, skipped: false }],
      suites: [],
    },
  });

  runReporter(reporter, 1, [failedSession]);
  const initialMessageCount = messages.length;
  runReporter(reporter, 2, [failedSession, passingSession]);

  const subsequentMessages = messages.slice(initialMessageCount);
  assert.equal(subsequentMessages.filter(message => message.startsWith('##teamcity[testStarted')).length, 1);
  assert.equal(subsequentMessages.filter(message => message.startsWith('##teamcity[testFailed')).length, 0);
  assert.equal(subsequentMessages.filter(message => message.startsWith('##teamcity[testFinished')).length, 1);
});

test('writes fresh per-run LCOV data and removes stale watch-cycle coverage', () => {
  const reportPath = path.join(os.tmpdir(), `wtr-coverage-${process.pid}-${Date.now()}`, 'lcov.info');
  const writes = [];
  const reporter = createTeamCityReporter({
    coverageReportPath: reportPath,
    coverageReportWriter: (coverageMap, file) => {
      writes.push({ coverageMap, file });
      fs.mkdirSync(path.dirname(file), { recursive: true });
      fs.writeFileSync(file, `TN:\nSF:${coverageMap.source}\n`);
    },
    write: () => {},
  });

  try {
    runReporter(reporter, 1, [], { coverageMap: { source: 'src/covered.js' } });
    assert.equal(fs.readFileSync(reportPath, 'utf8'), 'TN:\nSF:src/covered.js\n');
    assert.deepEqual(writes, [{ coverageMap: { source: 'src/covered.js' }, file: reportPath }]);

    runReporter(reporter, 2, [], undefined);
    assert.equal(fs.existsSync(reportPath), false);
    assert.equal(writes.length, 1);
  } finally {
    fs.rmSync(path.dirname(reportPath), { recursive: true, force: true });
  }
});

test('allows the bridge to configure coverage on an existing IDE reporter', () => {
  const writes = [];
  const reporter = createTeamCityReporter({
    coverageReportWriter: (coverageMap, reportPath) => writes.push({ coverageMap, reportPath }),
    write: () => {},
  });
  const coverageMap = { name: 'coverage-map' };

  reporter.setCoverageReportPath('/tmp/wtr/lcov.info');
  runReporter(reporter, 1, [], { coverageMap });

  assert.equal(reporter.coverageReportPath, '/tmp/wtr/lcov.info');
  assert.deepEqual(writes, [{ coverageMap, reportPath: '/tmp/wtr/lcov.info' }]);
});

test('brackets watch cycles so the IDE can finish and reset the test tree', () => {
  const messages = [];
  const reporter = createTeamCityReporter({ write: message => messages.push(message) });
  const failedSession = createSession({
    testRun: 1,
    testResults: {
      name: '',
      tests: [{ name: 'recovers after a fix', passed: false, skipped: false, error: { message: 'initial failure' } }],
      suites: [],
    },
  });
  const passingSession = createSession({
    testRun: 2,
    testResults: {
      name: '',
      tests: [{ name: 'recovers after a fix', passed: true, skipped: false }],
      suites: [],
    },
  });

  runReporter(reporter, 1, [failedSession]);
  runReporter(reporter, 1, [failedSession]);
  runReporter(reporter, 2, [failedSession, passingSession]);
  runReporter(reporter, 3, []);

  assert.deepEqual(messages.filter(message => message.startsWith('##teamcity[testing')), [
    '##teamcity[testingStarted]',
    '##teamcity[testingFinished]',
    '##teamcity[testingStarted]',
    '##teamcity[testingFinished]',
    '##teamcity[testingFinished]',
  ]);
  assert.equal(messages.filter(message => message.startsWith('##teamcity[testFailed')).length, 1);
});

test('labels file roots relative to the common directory of executed files', () => {
  const messages = [];
  const reporter = createTeamCityReporter({ write: message => messages.push(message) });
  const sessions = [
    createSession({ testFile: path.resolve('/wtr/project/packages/alpha/test/alpha.test.js') }),
    createSession({ testFile: path.resolve('/wtr/project/packages/beta/test/beta.test.js'), browser: 'Firefox' }),
  ];

  runReporter(reporter, 1, sessions);

  assert.ok(messages.some(message => message.startsWith("##teamcity[testSuiteStarted name='alpha/test/alpha.test.js (Chromium)'")));
  assert.ok(messages.some(message => message.startsWith("##teamcity[testSuiteStarted name='beta/test/beta.test.js (Firefox)'")));
  const fileRoots = messages.filter(message => message.startsWith('##teamcity[testSuiteStarted'));
  assert.equal(fileRoots.some(message => message.includes("name='/wtr/project")), false);
});

test('uses only file names when executed files share a directory', () => {
  const messages = [];
  const reporter = createTeamCityReporter({ write: message => messages.push(message) });
  const directory = path.resolve('/wtr/project/test');

  runReporter(reporter, 1, [
    createSession({ testFile: path.join(directory, 'first.test.js') }),
    createSession({ testFile: path.join(directory, 'second.test.js'), browser: 'Firefox' }),
  ]);

  assert.ok(messages.some(message => message.startsWith("##teamcity[testSuiteStarted name='first.test.js (Chromium)'")));
  assert.ok(messages.some(message => message.startsWith("##teamcity[testSuiteStarted name='second.test.js (Firefox)'")));
});

test('labels a single executed file by its basename', () => {
  const messages = [];
  const reporter = createTeamCityReporter({ write: message => messages.push(message) });

  runReporter(reporter, 1, [createSession({ testFile: path.resolve('/wtr/project/packages/ui/test/button.test.js') })]);

  assert.ok(messages.some(message => message.startsWith("##teamcity[testSuiteStarted name='button.test.js (Chromium)'")));
});

test('adds a source location hint pointing to the test declaration', () => {
  const messages = [];
  const reporter = createTeamCityReporter({ write: message => messages.push(message) });
  const testName = 'adds a source location hint pointing to the test declaration';
  const sourceLine = require('node:fs').readFileSync(__filename, 'utf8')
    .split(/\r?\n/)
    .findIndex(line => line.includes(`test('${testName}'`)) + 1;

  runReporter(reporter, 1, [createSession({
    testFile: __filename,
    testResults: { name: '', tests: [{ name: testName, passed: true }], suites: [] },
  })]);

  const started = messages.find(message => message.startsWith(`##teamcity[testStarted name='${testName}'`));
  assert.ok(started);
  assert.ok(started.includes(`locationHint='${pathToFileURL(__filename).href}:${sourceLine}'`));
});