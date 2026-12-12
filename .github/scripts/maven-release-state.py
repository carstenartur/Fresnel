#!/usr/bin/env python3
"""Validate local Maven Release Plugin history before publication or a development PR."""
from __future__ import annotations

import argparse
import json
from pathlib import PurePosixPath
import posixpath
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

NAMESPACE = {'m': 'http://maven.apache.org/POM/4.0.0'}
CONFIG = '.mvn/release-version.properties'
SEMVER = r'(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)'
SHA = re.compile(r'[0-9a-f]{40}\Z')


def require(condition, message):
    if not condition:
        raise ValueError(message)


def git(*args):
    return subprocess.check_output(['git', *args], text=True, stderr=subprocess.PIPE).strip()


def content(commit, path):
    return git('show', commit + ':' + path)


def tracked(commit, path):
    return git('ls-tree', '--name-only', commit, '--', path) == path


def descriptor_untracked(*commits):
    require(not git('ls-files', '--', 'release.properties'), 'Maven release.properties must be untracked')
    for commit in commits:
        require(not tracked(commit, 'release.properties'), 'Maven release.properties is committed at ' + commit)


def chain(start, end, minimum, maximum):
    require(SHA.fullmatch(start) is not None and SHA.fullmatch(end) is not None,
            'Commit arguments must be full lowercase SHAs')
    commits = git('rev-list', '--reverse', start + '..' + end).splitlines()
    require(minimum <= len(commits) <= maximum, 'Unexpected number of release metadata commits')
    previous = start
    for commit in commits:
        parents = git('rev-list', '--parents', '-n', '1', commit).split()[1:]
        require(parents == [previous], 'Release history must be a linear sequence from the expected baseline')
        previous = commit
    require(previous == end, 'Release history does not end at the expected commit')
    descriptor_untracked(start, *commits)
    return commits


def changed(start, end):
    return set(git('diff', '--no-renames', '--name-only', start, end).splitlines())


def reactor(commit):
    documents = {}
    pending = ['pom.xml']
    while pending:
        path = pending.pop()
        require(path not in documents, 'Reactor module is duplicated or cyclic: ' + path)
        document = ET.fromstring(content(commit, path))
        require(document.tag == '{' + NAMESPACE['m'] + '}project', 'Invalid Maven POM namespace: ' + path)
        documents[path] = document
        for module in document.findall('m:modules/m:module', NAMESPACE):
            value = (module.text or '').strip()
            require(value and not value.startswith('/') and '${' not in value,
                    'Release validation requires explicit repository-relative modules')
            child = posixpath.normpath(str(PurePosixPath(path).parent / value / 'pom.xml'))
            require(not child.startswith('../'), 'Reactor module leaves the repository')
            pending.append(child)
    return documents


def value(document, path):
    node = document.find(path, NAMESPACE)
    return node.text.strip() if node is not None and node.text else None


def project_version(document):
    return value(document, 'm:version') or value(document, 'm:parent/m:version')


def coordinate(document):
    return (value(document, 'm:groupId') or value(document, 'm:parent/m:groupId'),
            value(document, 'm:artifactId'))


def semantic_xml(element):
    return (element.tag, tuple(sorted(element.attrib.items())),
            ' '.join((element.text or '').split()), tuple(semantic_xml(child) for child in element))


def normalized_pom(document, version, tag, coordinates, path):
    require(project_version(document) == version, path + ' has an unexpected reactor version')
    nodes = document.findall('m:version', NAMESPACE)
    parent = document.find('m:parent', NAMESPACE)
    if parent is not None and (value(parent, 'm:groupId'), value(parent, 'm:artifactId')) in coordinates:
        nodes += parent.findall('m:version', NAMESPACE)
    require(nodes, path + ' has no version binding to this reactor')
    for node in nodes:
        require((node.text or '').strip() == version, path + ' has an unexpected parent/project version')
        node.text = '__reactor_version__'
    scm = document.find('m:scm', NAMESPACE)
    tags = document.findall('m:scm/m:tag', NAMESPACE)
    if path == 'pom.xml':
        require(len(tags) == 1, 'Root POM must declare exactly one SCM tag')
    require(len(tags) <= 1, path + ' has duplicate SCM tags')
    for node in tags:
        require((node.text or '').strip() == tag, path + ' has an unexpected SCM tag')
        scm.remove(node)
    if scm is not None and not len(scm) and not (scm.text or '').strip() and not scm.attrib:
        document.remove(scm)
    return semantic_xml(document)


def pom_transition(source, target, old_version, new_version, old_tag, new_tag):
    before, after = reactor(source), reactor(target)
    require(before.keys() == after.keys(), 'Reactor module list changed during release preparation')
    coordinates = {coordinate(document) for document in before.values()}
    for path in before:
        old = normalized_pom(before[path], old_version, old_tag, coordinates, path)
        new = normalized_pom(after[path], new_version, new_tag, coordinates, path)
        require(old == new, path + ' contains changes beyond reactor versions and SCM tag')
    return set(before)


def metadata_paths(commit):
    paths = {'CITATION.cff', CONFIG}
    if tracked(commit, 'CITATION.md'):
        paths.add('CITATION.md')
    return paths


def validate_metadata(commit, version, paths):
    citation = content(commit, 'CITATION.cff')
    versions = re.findall(r'^version:\s*[\"\']?([^\s\"\']+)[\"\']?\s*$', citation, re.M)
    require(versions == [version], 'CITATION.cff version does not match the release state')
    config = content(commit, CONFIG)
    versions = re.findall(r'^next\.release\.version=(\S+)\s*$', config, re.M)
    require(versions == [version.removesuffix('-SNAPSHOT')], 'Custom release version does not match the release state')
    if 'CITATION.md' in paths:
        markdown = content(commit, 'CITATION.md')
        prose = re.findall(r'\*\*Fresnel\*\*\. Version ([^\s]+)\.\s', markdown)
        bibtex = re.findall(r'^\s*version\s*=\s*\{([^}]+)\},?\s*$', markdown, re.M)
        require(prose == [version] and bibtex == [version], 'CITATION.md version does not match the release state')


def validate_candidate(baseline, candidate, release_version, tag):
    require(re.fullmatch(SEMVER, release_version) is not None, 'Release version must be canonical X.Y.Z')
    require(tag == release_version, 'Release tag must equal the release version')
    commits = chain(baseline, candidate, 1, 2)
    parent = baseline if len(commits) == 1 else commits[0]
    metadata = metadata_paths(baseline)
    if len(commits) == 2:
        require(changed(baseline, parent) <= metadata, 'Citation prelude contains unexpected changes')
    poms = pom_transition(parent, candidate, release_version + '-SNAPSHOT', release_version, 'HEAD', tag)
    require(changed(parent, candidate) == poms, 'Maven release commit must contain exactly the reactor POMs')
    require(changed(baseline, candidate) <= poms | metadata, 'Release candidate contains unexpected files')
    validate_metadata(candidate, release_version, metadata)
    require(git('cat-file', '-t', 'refs/tags/' + tag) == 'tag', 'Release tag must be annotated')
    require(git('rev-parse', 'refs/tags/' + tag + '^{commit}') == candidate,
            'Annotated release tag does not point to the candidate')
    return {'baseline': baseline, 'candidate': candidate, 'release_version': release_version,
            'tag': tag, 'poms': sorted(poms)}


def validate_development(candidate, development, next_snapshot):
    require(re.fullmatch(SEMVER + r'-SNAPSHOT', next_snapshot) is not None,
            'Development version must be canonical X.Y.Z-SNAPSHOT')
    commits = chain(candidate, development, 2, 2)
    release_version = project_version(reactor(candidate)['pom.xml'])
    require(isinstance(release_version, str) and re.fullmatch(SEMVER, release_version) is not None,
            'Candidate POM must declare a canonical release version')
    require(tuple(map(int, next_snapshot.removesuffix('-SNAPSHOT').split('.'))) >
            tuple(map(int, release_version.split('.'))), 'Development version must follow the release')
    poms = pom_transition(candidate, commits[0], release_version, next_snapshot, release_version, 'HEAD')
    require(changed(candidate, commits[0]) == poms, 'Maven development commit must contain exactly the reactor POMs')
    metadata = metadata_paths(candidate)
    require(changed(commits[0], development) <= metadata, 'Development metadata commit contains unexpected files')
    validate_metadata(candidate, release_version, metadata)
    validate_metadata(development, next_snapshot, metadata)
    return {'candidate': candidate, 'development': development, 'next_snapshot': next_snapshot,
            'poms': sorted(poms)}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    modes = parser.add_subparsers(dest='mode', required=True)
    candidate = modes.add_parser('candidate')
    for field in ('baseline', 'candidate', 'release-version', 'tag'):
        candidate.add_argument('--' + field, required=True)
    development = modes.add_parser('development')
    for field in ('candidate', 'development', 'next-snapshot'):
        development.add_argument('--' + field, required=True)
    args = vars(parser.parse_args())
    mode = args.pop('mode')
    try:
        result = validate_candidate(**args) if mode == 'candidate' else validate_development(**args)
        print(json.dumps(result, sort_keys=True))
        return 0
    except (ValueError, KeyError, subprocess.CalledProcessError, ET.ParseError) as error:
        print('::error::' + str(error), file=sys.stderr)
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
