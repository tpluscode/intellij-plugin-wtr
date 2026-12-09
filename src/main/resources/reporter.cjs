const fs = require('node:fs');
const path = require('node:path');
const { createRequire } = require('node:module');
const { pathToFileURL } = require('node:url');

const REPORTER_MARKER = Symbol.for('pl.t-code.intellij-plugin-wtr.teamcity-reporter');

function escapeServiceMessage(value) {
  return String(value ?? '')
    .replace(/\|/g, '||')
    .replace(/'/g, "|'")
    .replace(/\n/g, '|n')
    .replace(/\r/g, '|r')
    .replace(/\[/g, '|[')
    .replace(/\]/g, '|]');
}

function emit(write, name, attributes = {}) {
  const formattedAttributes = Object.entries(attributes)
    .map(([key, value]) => `${key}='${escapeServiceMessage(value)}'`)
    .join(' ');
  write(`##teamcity[${name}${formattedAttributes ? ` ${formattedAttributes}` : ''}]`);
}

function createTeamCityReporter(options = {}) {
  const {
    write = message => process.stdout.write(`${message}\n`),
    coverageReportWriter = writeLcovReport,
  } = options;
  let coverageReportPath = options.coverageReportPath;
  let lastReportedTestRun = -1;

  const reporter = {
    setCoverageReportPath(reportPath) {
      coverageReportPath = reportPath;
    },
    get coverageReportPath() {
      return coverageReportPath;
    },
    onTestRunFinished({ testRun, sessions, testCoverage }) {
      if (testRun <= lastReportedTestRun) return;
      lastReportedTestRun = testRun;

      if (coverageReportPath) {
        try {
          fs.rmSync(coverageReportPath, { force: true });
          if (testCoverage?.coverageMap) coverageReportWriter(testCoverage.coverageMap, coverageReportPath);
        } catch (error) {
          process.stderr.write(`WTR_IDE_COVERAGE_ERROR: ${error.message || error}\n`);
        }
      }

      const currentSessions = sessions.filter(candidate => candidate.testRun === testRun);
      if (currentSessions.length === 0) {
        emit(write, 'testingFinished');
        return;
      }

      emit(write, 'testingStarted');
      const commonRoot = findCommonDirectory(currentSessions.map(session => session.testFile).filter(Boolean));
      for (const session of currentSessions) {
        reportSession(session, write, relativeTestFile(session.testFile, commonRoot));
      }
      emit(write, 'testingFinished');
    },
  };

  reporter[REPORTER_MARKER] = true;
  return reporter;
}

function writeLcovReport(coverageMap, reportFile) {
  const requireFromProject = createRequire(path.resolve(process.cwd(), 'package.json'));
  const requireFromWtrCore = createRequire(requireFromProject.resolve('@web/test-runner-core'));
  const { createContext } = requireFromWtrCore('istanbul-lib-report');
  const reports = requireFromWtrCore('istanbul-reports');
  const context = createContext({ dir: path.dirname(reportFile), coverageMap });
  reports.create('lcovonly').execute(context);
}

function reportSession(session, write, relativeFile) {
  const file = relativeFile || 'Unknown test file';
  const browser = session.browser?.name || 'Unknown browser';
  const sessionName = `${file} (${browser})`;
  const sourceFile = session.sourceFile === undefined ? session.testFile : session.sourceFile;
  const source = readTestFile(sourceFile);
  emit(write, 'testSuiteStarted', {
    name: sessionName,
    ...sourceLocation(sourceFile),
  });

  if (session.testResults) {
    reportSuite(session.testResults, write, sourceFile, source);
  }

  for (const [index, error] of (session.errors || []).entries()) {
    const name = error.name || `Session error ${index + 1}`;
    emit(write, 'testStarted', { name, ...sourceLocation(sourceFile) });
    emit(write, 'testFailed', {
      name,
      message: error.message || name,
      details: error.stack || formatExpectedActual(error),
      type: error.name || 'Error',
    });
    emit(write, 'testFinished', { name, duration: 0 });
  }

  emit(write, 'testSuiteFinished', { name: sessionName });
}

function reportSuite(suite, write, testFile, source) {
  if (!suite.name) {
    reportSuiteContents(suite, write, testFile, source);
    return;
  }

  emit(write, 'testSuiteStarted', { name: suite.name, ...sourceLocation(testFile) });
  reportSuiteContents(suite, write, testFile, source);
  emit(write, 'testSuiteFinished', { name: suite.name });
}

function reportSuiteContents(suite, write, testFile, source) {
  for (const test of suite.tests || []) {
    reportTest(test, write, testFile, source);
  }

  for (const childSuite of suite.suites || []) {
    reportSuite(childSuite, write, testFile, source);
  }
}

function reportTest(test, write, testFile, source) {
  const name = test.name || 'Unnamed test';
  const line = findTestDeclarationLine(source, name);
  const location = sourceLocation(testFile, line);
  if (test.skipped) {
    emit(write, 'testIgnored', { name, message: test.error?.message || 'Skipped', ...location });
    return;
  }

  emit(write, 'testStarted', { name, ...location });
  if (!test.passed) {
    emit(write, 'testFailed', {
      name,
      message: test.error?.message || 'Test failed',
      details: test.error?.stack || formatExpectedActual(test.error),
      type: test.error?.name || 'AssertionError',
    });
  }
  emit(write, 'testFinished', { name, duration: Math.max(0, Math.round(test.duration || 0)) });
}

function formatExpectedActual(error = {}) {
  if (error.expected === undefined && error.actual === undefined) return '';
  return `Expected: ${error.expected ?? ''}\nActual: ${error.actual ?? ''}`;
}

function findCommonDirectory(testFiles) {
  if (testFiles.length === 0) return null;

  let commonDirectory = path.dirname(path.resolve(testFiles[0]));
  for (const testFile of testFiles.slice(1)) {
    const directory = path.dirname(path.resolve(testFile));
    while (!isSameOrChildDirectory(directory, commonDirectory)) {
      const parent = path.dirname(commonDirectory);
      if (parent === commonDirectory) return commonDirectory;
      commonDirectory = parent;
    }
  }
  return commonDirectory;
}

function isSameOrChildDirectory(directory, candidateParent) {
  const relativePath = path.relative(candidateParent, directory);
  return relativePath === '' || (
    relativePath !== '..' &&
    !relativePath.startsWith(`..${path.sep}`) &&
    !path.isAbsolute(relativePath)
  );
}

function relativeTestFile(testFile, commonRoot) {
  if (!testFile) return null;
  const absoluteFile = path.resolve(testFile);
  const relativePath = commonRoot ? path.relative(commonRoot, absoluteFile) : path.basename(absoluteFile);
  return (path.isAbsolute(relativePath) ? path.basename(absoluteFile) : relativePath)
    .split(path.sep)
    .join('/');
}

function readTestFile(testFile) {
  if (!testFile) return null;
  try {
    return fs.readFileSync(testFile, 'utf8');
  } catch {
    return null;
  }
}

function findTestDeclarationLine(source, testName) {
  if (!source) return undefined;
  const escapedName = testName.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  const declarationPattern = new RegExp(
    "\\b(?:it|test)(?:\\.(?:only|skip|todo))?\\s*\\(\\s*(['\"`])" + escapedName + "\\1",
  );
  const match = declarationPattern.exec(source);
  if (!match) return undefined;
  return source.slice(0, match.index).split(/\r?\n/).length;
}

function sourceLocation(testFile, line) {
  if (!testFile) return {};
  const url = pathToFileURL(path.resolve(testFile)).href;
  return { locationHint: line ? `${url}:${line}` : url };
}

module.exports = createTeamCityReporter;