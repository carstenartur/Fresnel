#!/usr/bin/env python3
"""Complete packages for an already published Maven release, using its exact tag."""
from __future__ import annotations

import argparse
from datetime import datetime
import importlib.util
import json
import os
from pathlib import Path
import re
import subprocess
import sys

spec = importlib.util.spec_from_file_location('publication_state', Path(__file__).with_name('release-publication-state.py'))
publication = importlib.util.module_from_spec(spec)
spec.loader.exec_module(publication)
require = publication.require


class PackageAdapter(publication.Adapter):
    def command(self, args, binary=False):
        if args[:3] == ['gh', 'run', 'watch']:
            print(f"Waiting for packages: https://github.com/{self.expected['repo']}/actions/runs/{args[3]}", flush=True)
        return super().command(args, binary)


def timestamp(value):
    require(isinstance(value, str), 'publication timestamps are required')
    result = datetime.fromisoformat(value)
    require(result.tzinfo is not None, 'publication timestamps must include a timezone')
    return result


def release_binding(adapter, release_version):
    repository = adapter.expected['repo']
    candidate = adapter.expected['candidate']
    release = adapter.api('releases/tags/' + release_version)
    release_id = release.get('id')
    require(type(release_id) is int and release_id > 0
            and release.get('url') == f'https://api.github.com/repos/{repository}/releases/{release_id}'
            and release.get('tag_name') == release_version
            and release.get('draft') is False and release.get('prerelease') is False,
            'expected an exact, public, non-prerelease release')
    timestamp(release.get('published_at'))

    tag_ref = adapter.ref('tags/' + release_version)
    require(tag_ref.get('type') == 'tag' and publication.SHA.fullmatch(tag_ref.get('sha', '')) is not None,
            'release tag must be annotated')
    tag = adapter.api('git/tags/' + tag_ref['sha'])
    require(tag.get('sha') == tag_ref['sha'] and tag.get('tag') == release_version
            and tag.get('object') == {
                'sha': candidate, 'type': 'commit',
                'url': f'https://api.github.com/repos/{repository}/git/commits/{candidate}'},
            'release tag does not identify the publication commit')
    return {'release_id': release_id, 'published_at': release['published_at'], 'tag_object': tag_ref['sha']}


def complete(adapter, publication_run_id, release_version):
    repository = adapter.expected['repo']
    candidate = adapter.expected['candidate']
    require(re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9_.-]*/[A-Za-z0-9][A-Za-z0-9_.-]*', repository) is not None, 'invalid repository')
    require(publication.SHA.fullmatch(candidate) is not None, 'candidate must be a full lowercase SHA')
    require(publication.SEMVER.fullmatch(release_version) is not None, 'release version must be canonical X.Y.Z')
    run_id = publication.numeric_id(publication_run_id)
    run = adapter.api(f'actions/runs/{run_id}')
    require(type(run.get('id')) is int and run['id'] == run_id
            and run.get('repository', {}).get('full_name') == repository
            and run.get('head_repository', {}).get('full_name') == repository
            and run.get('path') == '.github/workflows/publish-release.yml'
            and run.get('event') == 'workflow_dispatch'
            and run.get('head_sha') == candidate
            and run.get('status') == 'completed'
            and run.get('conclusion') in ('success', 'failure')
            and type(run.get('run_attempt')) is int and run['run_attempt'] > 0,
            'publication run identity, source or completion mismatch')

    # A failed publisher may already have published the release before a
    # housekeeping failure. A draft or absent release never permits dispatch.
    before = release_binding(adapter, release_version)
    require(timestamp(before['published_at']) >= timestamp(run.get('created_at')),
            'release predates the publication run')

    request = f'release-{release_version}-{run_id}'
    package_run_id = adapter.dispatch_and_wait(
        'release-package.yml', release_version,
        {'release_tag': release_version, 'request_id': request},
        f'Release Packages {release_version} {request}')
    require(release_binding(adapter, release_version) == before,
            'published release identity changed during package completion')
    return {'publication_run_id': run_id, 'publication_conclusion': run['conclusion'],
            'release_id': before['release_id'], 'release_version': release_version,
            'candidate_sha': candidate, 'package_run_id': package_run_id}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for field in ('repository', 'publication-run-id', 'release-version', 'candidate-sha'):
        parser.add_argument('--' + field, required=True)
    args = parser.parse_args()
    try:
        adapter = PackageAdapter(expected={'repo': args.repository, 'candidate': args.candidate_sha})
        result = complete(adapter, args.publication_run_id, args.release_version)
        print(json.dumps(result, sort_keys=True))
        if os.environ.get('GITHUB_OUTPUT'):
            with open(os.environ['GITHUB_OUTPUT'], 'a') as output:
                output.write(f"package_run_id={result['package_run_id']}\n")
        if os.environ.get('GITHUB_STEP_SUMMARY'):
            with open(os.environ['GITHUB_STEP_SUMMARY'], 'a') as summary:
                summary.write(f"\nPlatform packages attached: https://github.com/{args.repository}/actions/runs/{result['package_run_id']}\n")
        return 0
    except (ValueError, KeyError, subprocess.CalledProcessError, json.JSONDecodeError) as error:
        print(f'::error::Package completion failed; preserve the published release and inspect its package run: {error}', file=sys.stderr)
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
