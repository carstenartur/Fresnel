#!/usr/bin/env python3
"""Exercise published-release completion at the GitHub API and command boundary."""
import copy
import importlib.util
from pathlib import Path
import subprocess
import unittest

spec = importlib.util.spec_from_file_location('complete_packages', Path(__file__).with_name('complete-release-packages.py'))
M = importlib.util.module_from_spec(spec)
spec.loader.exec_module(M)

REPO = 'carstenartur/Fresnel'
HEAD = 'a' * 40
TAG = 'b' * 40
VERSION = '1.2.3'
PUBLICATION = 120
PACKAGE = 123
REQUEST = f'release-{VERSION}-{PUBLICATION}'
TITLE = f'Release Packages {VERSION} {REQUEST}'


class GitHubFixture(M.publication.Adapter):
    def __init__(self):
        super().__init__(expected={'repo': REPO, 'candidate': HEAD})
        self.publication_run = {
            'id': PUBLICATION, 'repository': {'full_name': REPO}, 'head_repository': {'full_name': REPO},
            'head_sha': HEAD, 'path': '.github/workflows/publish-release.yml', 'event': 'workflow_dispatch',
            'status': 'completed', 'conclusion': 'success', 'run_attempt': 1, 'created_at': '2026-12-12T10:00:00Z'}
        self.release = {'id': 42, 'url': f'https://api.github.com/repos/{REPO}/releases/42',
                        'tag_name': VERSION, 'draft': False, 'prerelease': False, 'published_at': '2026-12-12T10:05:00Z'}
        self.tag_ref = {'sha': TAG, 'type': 'tag'}
        self.tag = {'sha': TAG, 'tag': VERSION, 'object': {
            'sha': HEAD, 'type': 'commit', 'url': f'https://api.github.com/repos/{REPO}/git/commits/{HEAD}'}}
        self.runs = []
        self.package_job = {'id': 789, 'name': 'Attach verified platform packages', 'run_id': PACKAGE,
                            'run_attempt': 1, 'head_sha': HEAD, 'status': 'completed', 'conclusion': 'success'}
        self.effects = []
        self.watches = []
        self.failed_during_watch = False
        self.after_watch = lambda: None

    def package(self, **overrides):
        return {'id': PACKAGE, 'display_title': TITLE, 'head_sha': HEAD,
                'status': 'completed', 'conclusion': 'success', 'run_attempt': 1, **overrides}

    def api(self, suffix, *args):
        if suffix == f'actions/runs/{PUBLICATION}':
            return copy.deepcopy(self.publication_run)
        if suffix == 'releases/tags/' + VERSION:
            if self.release is None:
                raise subprocess.CalledProcessError(1, ['gh', 'api'], stderr='HTTP 404: Not Found')
            return copy.deepcopy(self.release)
        if suffix == 'git/ref/tags/' + VERSION:
            return {'object': copy.deepcopy(self.tag_ref)}
        if suffix == 'git/tags/' + TAG:
            return copy.deepcopy(self.tag)
        if suffix.startswith('actions/workflows/release-package.yml/runs?'):
            # A matching request on a later page must still be reused.
            return [{'workflow_runs': []}, {'workflow_runs': copy.deepcopy(self.runs)}]
        if suffix == f'actions/runs/{PACKAGE}':
            return copy.deepcopy(self.runs[0])
        if suffix == f'actions/runs/{PACKAGE}/attempts/1/jobs?per_page=100':
            return [{'jobs': []}, {'jobs': [copy.deepcopy(self.package_job)]}]
        raise AssertionError('Unexpected API request: ' + suffix)

    def command(self, args, binary=False):
        if args[:3] == ['gh', 'workflow', 'run']:
            self.effects.append(args)
            self.runs = [self.package(status='in_progress', conclusion=None)]
            return ''
        if args[:3] == ['gh', 'run', 'watch']:
            self.watches.append(args)
            if self.failed_during_watch:
                self.runs[0].update(status='completed', conclusion='failure')
                raise subprocess.CalledProcessError(1, args, stderr='package build failed')
            self.runs[0].update(status='completed', conclusion='success')
            self.after_watch()
            return ''
        raise AssertionError('Unexpected command: ' + repr(args))


class CompletePackagesTest(unittest.TestCase):
    def setUp(self):
        self.github = GitHubFixture()

    def complete(self):
        return M.complete(self.github, str(PUBLICATION), VERSION)

    def rejected(self, message=None):
        with self.assertRaises((ValueError, subprocess.CalledProcessError)) as caught:
            self.complete()
        if message:
            self.assertIn(message, str(caught.exception))
        self.assertEqual([], self.github.effects)

    def test_published_release_dispatches_immutable_tag_and_waits_for_attachment(self):
        result = self.complete()
        self.assertEqual(PACKAGE, result['package_run_id'])
        self.assertEqual(HEAD, result['candidate_sha'])
        self.assertEqual(1, len(self.github.effects))
        command = self.github.effects[0]
        self.assertEqual('release-package.yml', command[3])
        self.assertEqual(REPO, command[command.index('--repo') + 1])
        self.assertEqual(VERSION, command[command.index('--ref') + 1])
        self.assertIn('release_tag=' + VERSION, command)
        self.assertIn('request_id=' + REQUEST, command)
        self.assertEqual(1, len(self.github.watches))

    def test_published_release_after_publisher_failure_still_completes_packages(self):
        self.github.publication_run['conclusion'] = 'failure'
        result = self.complete()
        self.assertEqual('failure', result['publication_conclusion'])
        self.assertEqual(PACKAGE, result['package_run_id'])

    def test_cancelled_or_other_terminal_publisher_states_never_dispatch(self):
        for conclusion in ('cancelled', 'timed_out', 'action_required', 'neutral', 'skipped', 'stale'):
            with self.subTest(conclusion=conclusion):
                self.github.publication_run['conclusion'] = conclusion
                self.rejected('publication run')
        self.assertEqual([], self.github.watches)

    def test_retry_reuses_finished_request_without_second_dispatch(self):
        self.complete()
        self.complete()
        self.assertEqual(1, len(self.github.effects))

    def test_running_request_is_reused_and_watched(self):
        self.github.runs = [self.github.package(status='in_progress', conclusion=None)]
        self.assertEqual(PACKAGE, self.complete()['package_run_id'])
        self.assertEqual([], self.github.effects)
        self.assertEqual(1, len(self.github.watches))

    def test_failed_or_cancelled_request_is_not_redispatched(self):
        for conclusion in ('failure', 'cancelled', 'timed_out', 'action_required'):
            with self.subTest(conclusion=conclusion):
                self.github.runs = [self.github.package(conclusion=conclusion)]
                self.rejected('https://github.com/' + REPO + '/actions/runs/123')
        self.assertEqual([], self.github.watches)

    def test_package_failure_while_waiting_propagates(self):
        self.github.failed_during_watch = True
        with self.assertRaises(subprocess.CalledProcessError):
            self.complete()
        self.assertEqual(1, len(self.github.effects))

    def test_release_identity_change_during_attachment_is_reported(self):
        self.github.after_watch = lambda: self.github.release.update(
            id=43, url=f'https://api.github.com/repos/{REPO}/releases/43')
        with self.assertRaisesRegex(ValueError, 'identity changed'):
            self.complete()
        self.assertEqual(1, len(self.github.effects))

    def test_package_assets_and_api_timestamps_may_change_during_attachment(self):
        self.github.after_watch = lambda: self.github.release.update(
            assets=[{'id': 42, 'download_count': 1}], updated_at='2026-12-12T10:15:00Z')
        self.assertEqual(PACKAGE, self.complete()['package_run_id'])

    def test_ambiguous_request_is_not_dispatched(self):
        self.github.runs = [self.github.package(), self.github.package(id=124)]
        self.rejected('ambiguous')

    def test_existing_request_for_another_commit_is_not_accepted(self):
        self.github.runs = [self.github.package(head_sha='c' * 40)]
        self.rejected('head differs')

    def test_validation_only_success_is_not_package_completion(self):
        self.github.runs = [self.github.package()]
        self.github.package_job['conclusion'] = 'skipped'
        self.rejected('package attachment')

    def test_missing_draft_or_prerelease_never_dispatches(self):
        for release in (None, dict(self.github.release, draft=True), dict(self.github.release, prerelease=True),
                        dict(self.github.release, published_at=None), dict(self.github.release, tag_name='1.2.4')):
            with self.subTest(release=release):
                original = self.github.release
                self.github.release = release
                self.rejected()
                self.github.release = original

    def test_release_from_before_publication_run_is_rejected(self):
        self.github.release['published_at'] = '2026-12-12T09:00:00Z'
        self.rejected('predates')

    def test_wrong_publisher_identity_or_unfinished_publication_never_dispatches(self):
        cases = [('id', 121), ('repository', {'full_name': 'other/repository'}),
                 ('head_repository', {'full_name': 'other/repository'}), ('head_sha', 'c' * 40),
                 ('path', '.github/workflows/ci.yml'), ('event', 'push'),
                 ('status', 'in_progress'), ('conclusion', None), ('run_attempt', 0)]
        for field, value in cases:
            with self.subTest(field=field):
                old = self.github.publication_run[field]
                self.github.publication_run[field] = value
                self.rejected('publication run')
                self.github.publication_run[field] = old

    def test_lightweight_or_moved_tag_never_dispatches(self):
        self.github.tag_ref['type'] = 'commit'
        self.rejected('annotated')
        self.github.tag_ref['type'] = 'tag'
        self.github.tag['object']['sha'] = 'c' * 40
        self.rejected('publication commit')

    def test_invalid_cli_id_version_or_candidate_is_rejected_before_dispatch(self):
        for run_id, version in [('01', VERSION), (str(PUBLICATION), 'v1.2.3'), (str(PUBLICATION), '1.2.3-SNAPSHOT')]:
            with self.subTest(run_id=run_id, version=version), self.assertRaises(ValueError):
                M.complete(self.github, run_id, version)
        self.github.expected['candidate'] = 'short'
        self.rejected('lowercase SHA')


if __name__ == '__main__':
    unittest.main()
