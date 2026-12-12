#!/usr/bin/env python3
"""Verify Maven release commit boundaries against disposable real Git histories."""
from __future__ import annotations

import json
from pathlib import Path
import subprocess
import tempfile
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / '.github/scripts/maven-release-state.py'
NS = {'m': 'http://maven.apache.org/POM/4.0.0'}
ET.register_namespace('', NS['m'])
CONFIG = '.mvn/release-version.properties'
POMS = ['pom.xml', *(
    f'{module.text}/pom.xml' for module in ET.parse(ROOT / 'pom.xml').findall('m:modules/m:module', NS)
)]


class ReleaseMetadataCommitsTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.repo = Path(self.temp.name)
        for path in POMS:
            target = self.repo / path
            target.parent.mkdir(parents=True, exist_ok=True)
            document = ET.parse(ROOT / path)
            root = document.getroot()
            for version in [root.find('m:version', NS), root.find('m:parent/m:version', NS)]:
                if version is not None:
                    version.text = '7.8.9-SNAPSHOT'
            if path == 'pom.xml':
                scm = root.find('m:scm', NS)
                if scm is None:
                    scm = ET.SubElement(root, '{' + NS['m'] + '}scm')
                tag = scm.find('m:tag', NS)
                if tag is None:
                    tag = ET.SubElement(scm, '{' + NS['m'] + '}tag')
                tag.text = 'HEAD'
            document.write(target, encoding='unicode')
        self.metadata('7.8.9-SNAPSHOT')
        (self.repo / '.gitignore').write_text('release.properties\n')
        self.git('init', '-q', '-b', 'main')
        self.git('config', 'user.name', 'Release contract test')
        self.git('config', 'user.email', 'release-contract@example.invalid')
        self.baseline = self.commit('snapshot baseline')

    def git(self, *args):
        return subprocess.check_output(['git', *args], cwd=self.repo, text=True, stderr=subprocess.PIPE).strip()

    def commit(self, message):
        self.git('add', '.')
        self.git('commit', '-qm', message)
        return self.git('rev-parse', 'HEAD')

    def metadata(self, version):
        (self.repo / 'CITATION.cff').write_text('cff-version: 1.2.0\nversion: "' + version + '"\n')
        (self.repo / 'CITATION.md').write_text('Carsten Hammer. **Fresnel**. Version ' + version + '. 2026.\n\n'
                                                '```bibtex\n  version = {' + version + '},\n```\n')
        path = self.repo / CONFIG
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text('next.release.version=' + version.removesuffix('-SNAPSHOT') + '\n')

    def maven_poms(self, version, tag):
        for path in POMS:
            document = ET.parse(self.repo / path)
            root = document.getroot()
            for node in [root.find('m:version', NS), root.find('m:parent/m:version', NS)]:
                if node is not None:
                    node.text = version
            for node in root.findall('m:scm/m:tag', NS):
                node.text = tag
            ET.indent(document, space='    ')
            document.write(self.repo / path, encoding='unicode')

    def candidate(self):
        self.metadata('7.8.9')
        self.commit('release citations')
        self.maven_release_commit()
        return self.candidate_sha

    def maven_release_commit(self):
        self.maven_poms('7.8.9', '7.8.9')
        self.candidate_sha = self.commit('[maven-release-plugin] prepare release 7.8.9')
        self.git('tag', '-a', '7.8.9', '-m', 'Release 7.8.9')

    def development(self):
        candidate = self.candidate()
        self.maven_poms('7.8.10-SNAPSHOT', 'HEAD')
        self.commit('[maven-release-plugin] prepare for next development iteration')
        self.metadata('7.8.10-SNAPSHOT')
        return candidate, self.commit('next development citations')

    def check_candidate(self, expected=True, **overrides):
        fields = {'baseline': self.baseline, 'candidate': self.candidate_sha,
                  'release-version': '7.8.9', 'tag': '7.8.9', **overrides}
        return self.check('candidate', expected, fields)

    def check(self, mode, expected, fields):
        args = ['python3', str(SCRIPT), mode]
        for key, value in fields.items():
            args += ['--' + key, value]
        run = subprocess.run(args, cwd=self.repo, text=True, capture_output=True, timeout=20)
        self.assertEqual(expected, run.returncode == 0, run.stdout + run.stderr)
        if expected:
            json.loads(run.stdout)
        return run

    def amend(self, message='unexpected metadata'):
        self.git('add', '.')
        self.git('commit', '--amend', '-qm', message)
        self.candidate_sha = self.git('rev-parse', 'HEAD')
        self.git('tag', '-f', '-a', '7.8.9', '-m', 'Release 7.8.9')

    def test_candidate_accepts_optional_metadata_prelude_and_all_reactor_poms(self):
        self.candidate()
        self.check_candidate()

    def test_candidate_accepts_ready_metadata_without_an_empty_prelude_commit(self):
        self.metadata('7.8.9')
        self.baseline = self.commit('already prepared citations')
        self.maven_release_commit()
        self.check_candidate()

    def test_development_accepts_maven_commit_followed_by_citations_and_config(self):
        candidate, development = self.development()
        self.check('development', True, {'candidate': candidate, 'development': development,
                                        'next-snapshot': '7.8.10-SNAPSHOT'})

    def test_maven_descriptor_may_be_present_and_untracked(self):
        self.candidate()
        (self.repo / 'release.properties').write_text('completedPhase=end-release\nscm.tag=7.8.9\n')
        self.check_candidate()

    def test_tracked_maven_descriptor_is_rejected(self):
        self.candidate()
        (self.repo / 'release.properties').write_text('completedPhase=end-release\n')
        self.git('add', '-f', 'release.properties')
        self.check_candidate(False)

    def test_candidate_rejects_runtime_change_even_inside_the_prelude(self):
        self.metadata('7.8.9')
        (self.repo / 'runtime.java').write_text('new source code\n')
        self.commit('incorrect prelude')
        self.maven_release_commit()
        self.check_candidate(False)

    def test_candidate_rejects_non_version_xml_change(self):
        self.candidate()
        p = self.repo / 'pom.xml'
        p.write_text(p.read_text().replace('Maven', 'Changed Maven').replace('<name>', '<name>Changed '))
        self.amend()
        self.check_candidate(False)

    def test_candidate_rejects_dependency_version_change(self):
        self.candidate()
        document = ET.parse(self.repo / 'pom.xml')
        dependency = document.find('m:dependencyManagement/m:dependencies/m:dependency/m:version', NS)
        dependency.text = '99.0.0'
        document.write(self.repo / 'pom.xml', encoding='unicode')
        self.amend()
        self.check_candidate(False)

    def test_candidate_rejects_missing_module_bump(self):
        self.candidate()
        module = POMS[-1]
        (self.repo / module).write_text(self.git('show', self.baseline + ':' + module))
        self.amend()
        self.check_candidate(False)

    def test_candidate_rejects_added_module(self):
        self.candidate()
        document = ET.parse(self.repo / 'pom.xml')
        ET.SubElement(document.find('m:modules', NS), '{' + NS['m'] + '}module').text = 'extra'
        document.write(self.repo / 'pom.xml', encoding='unicode')
        self.amend()
        self.check_candidate(False)

    def test_candidate_rejects_wrong_or_lightweight_tag(self):
        self.candidate()
        self.git('tag', '-f', '7.8.9', self.candidate_sha)
        self.check_candidate(False)
        self.git('tag', '-f', '-a', '7.8.9', self.baseline, '-m', 'wrong candidate')
        self.check_candidate(False)

    def test_candidate_rejects_wrong_citation_and_config_versions(self):
        for path, replacement in [('CITATION.cff', 'version: "8.0.0"\n'),
                                  ('CITATION.md', 'Carsten Hammer. **Fresnel**. Version 8.0.0. 2026.\n'),
                                  (CONFIG, 'next.release.version=8.0.0\n')]:
            with self.subTest(path=path):
                self.metadata('7.8.9')
                (self.repo / path).write_text(replacement)
                self.commit('incorrect citation or version configuration')
                self.maven_release_commit()
                self.assertIn('version', self.check_candidate(False).stderr)
                self.git('reset', '--hard', self.baseline)
                self.git('tag', '-d', '7.8.9')

    def test_candidate_rejects_noncanonical_release_version_and_tag(self):
        self.candidate()
        for field, value in [('release-version', '07.8.9'), ('release-version', '7.8.9-SNAPSHOT'),
                             ('tag', 'v7.8.9')]:
            with self.subTest(field=field, value=value):
                self.check_candidate(False, **{field: value})

    def test_candidate_rejects_more_than_two_commits(self):
        self.metadata('7.8.9')
        self.commit('first prelude')
        self.git('commit', '--allow-empty', '-qm', 'second prelude')
        self.maven_release_commit()
        self.check_candidate(False)

    def test_candidate_rejects_merge_history_within_two_commits(self):
        self.git('switch', '-qc', 'side')
        self.metadata('7.8.9')
        self.commit('side metadata')
        self.git('switch', '-q', 'main')
        self.git('merge', '--no-ff', 'side', '-qm', 'merge metadata')
        self.candidate_sha = self.git('rev-parse', 'HEAD')
        self.git('tag', '-a', '7.8.9', '-m', 'Release 7.8.9')
        self.assertIn('linear sequence', self.check_candidate(False).stderr)

    def test_candidate_allows_citation_markdown_only_when_it_is_tracked(self):
        self.git('rm', 'CITATION.md')
        self.baseline = self.commit('repository without citation markdown')
        self.metadata('7.8.9')
        (self.repo / 'CITATION.md').unlink()
        self.commit('release citation')
        self.maven_release_commit()
        self.check_candidate()

    def test_candidate_rejects_release_metadata_in_the_plugin_pom_commit(self):
        self.maven_poms('7.8.9', '7.8.9')
        self.metadata('7.8.9')
        self.candidate_sha = self.commit('combined commit')
        self.git('tag', '-a', '7.8.9', '-m', 'release')
        self.check_candidate(False)

    def test_development_rejects_changed_code_and_wrong_scm_tag(self):
        candidate, development = self.development()
        (self.repo / 'runtime.java').write_text('wrong code')
        self.git('add', '.')
        self.git('commit', '--amend', '-qm', 'metadata containing unexpected source')
        development = self.git('rev-parse', 'HEAD')
        result = self.check('development', False, {'candidate': candidate, 'development': development,
                                                   'next-snapshot': '7.8.10-SNAPSHOT'})
        self.assertIn('unexpected files', result.stderr)
        self.git('reset', '--hard', candidate)
        self.maven_poms('7.8.10-SNAPSHOT', '7.8.9')
        self.commit('wrong next SCM tag')
        self.metadata('7.8.10-SNAPSHOT')
        development = self.commit('next metadata')
        self.check('development', False, {'candidate': candidate, 'development': development,
                                         'next-snapshot': '7.8.10-SNAPSHOT'})

    def test_development_rejects_missing_metadata_commit(self):
        candidate = self.candidate()
        self.maven_poms('7.8.10-SNAPSHOT', 'HEAD')
        development = self.commit('next poms only')
        self.check('development', False, {'candidate': candidate, 'development': development,
                                         'next-snapshot': '7.8.10-SNAPSHOT'})


if __name__ == '__main__':
    unittest.main()
