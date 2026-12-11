"""Destructive test-data creation against an explicitly named isolated demo server.

Python 3 standard library only; optional acceptance tooling, not an app dependency.
Never point this at a production database. Metric confirmation below is a test
fixture only and is not project-owner approval of the PROPOSED formula.
"""
import argparse
import concurrent.futures
import hashlib
import json
import math
import os
from pathlib import Path
import time
import urllib.error
import urllib.parse
import urllib.request
from uuid import uuid4
from xml.etree import ElementTree


class Api:
    def __init__(self, base, login=None):
        self.base = base.rstrip('/')
        self.cookie = ''
        self.csrf = ''
        if login:
            body, headers, _ = self.request('POST', '/auth/login', {
                'loginName': login, 'password': os.environ.get('LAWARG_TEST_PASSWORD', 'demo1234')})
            self.cookie = headers['Set-Cookie'].split(';')[0]
            self.csrf = body['csrfToken']
            self.user_id = body['userId']

    def request(self, method, path, body=None, revision=None, expected=(200,), form=False, raw=False, operation=None):
        headers = {'Cookie': self.cookie, 'X-XSRF-TOKEN': self.csrf}
        data = None
        if body is not None:
            headers['Content-Type'] = 'application/x-www-form-urlencoded' if form else 'application/json'
            data = urllib.parse.urlencode(body).encode() if form else json.dumps(body, ensure_ascii=False).encode()
        if revision is not None:
            if method == 'PUT' and str(revision) == '0' and path.endswith(('/segmentation-proposals/me', '/drafts/me', '/attempts/me')):
                headers['If-None-Match'] = '*'
            else:
                headers['If-Match'] = f'"{revision}"'
        if operation is not None:
            headers['Idempotency-Key'] = str(operation)
        req = urllib.request.Request(self.base + '/api/v1' + path, data=data, headers=headers, method=method)
        try:
            response = urllib.request.urlopen(req, timeout=120)
        except urllib.error.HTTPError as error:
            response = error
        with response:
            payload = response.read()
            status = response.status
            response_headers = response.headers
        assert status in expected, (method, path, status, payload.decode(errors='replace')[:1500])
        result = payload if raw else (json.loads(payload) if payload else None)
        return result, response_headers, status

    def get(self, path, **kw):
        return self.request('GET', path, **kw)[0]

    def post(self, path, body=None, **kw):
        return self.request('POST', path, {} if body is None else body, **kw)[0]


def create_task(actors, guide_id, text, kind, name, redaction=None):
    creator = actors['creator']
    original = text if redaction is None else redaction['original']
    document = creator.post('/documents/import', {'documentType': 'ORDINARY', 'title': name,
        'answerPublic': str(kind == 'DEMO').lower(), 'metadata': '{}', 'text': original}, expected=(201,), form=True, operation=uuid4())
    if redaction is not None:
        revisions = f"/documents/{document['documentId']}/revisions"
        old_id = document['revisionId']
        document = creator.post(revisions, {'text': text, 'redactionScope': redaction['scope'],
            'redactionNote': redaction['note']}, expected=(201,), revision=document['revisionNo'], operation=uuid4())
        assert document['revisionId'] != old_id
        assert creator.get(f'{revisions}/{old_id}')['redaction']['applied'] is False
    assert document['textLengthCp'] == len(text)
    scope = creator.post(f"/documents/{document['documentId']}/scopes", {
        'revisionId': document['revisionId'], 'startCp': 0, 'endCp': len(text)}, expected=(201,),
        revision=document['revisionNo'], operation=uuid4())
    task = creator.post('/tasks', {'name': name, 'scopeId': scope['id'], 'guideVersionId': guide_id,
        'kind': kind, 'annotatorIds': [actors['annotator_a'].user_id] +
            ([actors['annotator_b'].user_id] if kind == 'FORMAL' else []),
        'adjudicatorId': actors['adjudicator'].user_id}, expected=(201,), operation=uuid4())
    return task


def unify(actors, task, text, count, definition=None):
    tid = task['id']
    path = f'/tasks/{tid}'
    ends = [len(text) * (i + 1) // count for i in range(count)]
    spans = [{'startCp': 0 if i == 0 else ends[i - 1], 'endCp': end} for i, end in enumerate(ends)]
    proposal_ids = []
    for name in ('annotator_a', 'annotator_b') if task['kind'] == 'FORMAL' else ('annotator_a',):
        actor = actors[name]
        current = actor.get(path + '/segmentation-proposals/me')
        proposal = actor.request('PUT', path + '/segmentation-proposals/me', {'spans': spans}, current['revision'])[0]
        actor.post(path + '/segmentation-proposals/me/submit',
                   revision=proposal['revision'], operation=uuid4())
        proposal_ids.append(proposal['segVersionId'])
    adj = actors['adjudicator']
    if task['kind'] == 'FORMAL':
        author = actors['annotator_a']
        own = path + '/segmentation-proposals/me'
        current = author.get(own)
        adj.post(path + '/segmentation-proposals/' + current['segVersionId'] + '/feedback',
                 {'note': '合成验收：调整误切边界后重新提交'}, revision=current['revision'],
                 operation=uuid4(), expected=(201,))
        returned = author.get(own)
        assert returned['feedback']['proposalId'] == proposal_ids[0]
        fresh = author.post(own + '/revisions', revision=returned['revision'], operation=uuid4(), expected=(201,))
        assert fresh['segVersionId'] != proposal_ids[0]
        saved = author.request('PUT', own, {'spans': spans}, fresh['revision'])[0]
        author.post(own + '/submit', revision=saved['revision'], operation=uuid4())
        proposal_ids[0] = fresh['segVersionId']
    metric = adj.post(path + '/metrics', {'definitionId': definition, 'proposalIds': proposal_ids,
        'evidence': 'Isolated acceptance fixture; not project-owner metric approval'}) if definition else None
    result = adj.post(path + '/unified-segmentations', {'proposalIds': proposal_ids, 'spans': spans,
        'metricId': metric['id'] if metric else None, 'reason': 'Synthetic acceptance only'},
        revision=adj.get(path)['revision'], operation=uuid4())
    draft = actors['annotator_a'].get(path + '/drafts/me')
    assert draft['segVersionId'] == result['unifiedId']
    assert ''.join(s['quote'] for s in draft['segments']) == text
    return draft


def draft_payload(draft, relation_count=1, depth=1):
    segments = [s['segmentId'] for s in draft['segments']]
    nodes = []
    roots = []
    for i in range(relation_count):
        rid = str(uuid4())
        left = {'relationId': nodes[-1]['id']} if 0 < i < depth else {'segmentId': segments[i % (len(segments) - 1)]}
        right = {'segmentId': segments[(i + 1) % len(segments)]}
        nodes.append({'id': rid, 'kind': 'S', 'args': [left, right]})
        if i < depth - 1:
            continue
        roots.append(rid)
    return {'segVersionId': draft['segVersionId'], 'guideVersionId': draft['guideVersionId'],
        'elements': [{'segmentId': sid, 'labelCode': 'SF' if i % 2 == 0 else 'SM'} for i, sid in enumerate(segments)],
        'relationNodes': nodes, 'roots': roots}


def decision(actor, task_path, body):
    draft = actor.get(task_path + '/adjudication-draft')
    return actor.post(task_path + '/decisions', {**body, 'segVersionId': draft['segVersionId']},
                      revision=draft['revision'], operation=uuid4())


def finish(actors, task, draft):
    path = f"/tasks/{task['id']}"
    snapshots = []
    first_payload = None
    for name in ('annotator_a', 'annotator_b') if task['kind'] == 'FORMAL' else ('annotator_a',):
        actor = actors[name]
        own = actor.get(path + '/drafts/me')
        payload = draft_payload(own)
        saved = actor.request('PUT', path + '/drafts/me', payload, own['revision'])[0]
        body = {'segVersionId': saved['segVersionId']}
        operation = uuid4()
        submission = actor.post(path + '/submissions', body, revision=saved['revision'], operation=operation)
        assert actor.post(path + '/submissions', body, revision=saved['revision'], operation=operation) == submission
        snapshots.append(submission['snapshotId'])
        if first_payload is None:
            first_payload = payload
    adj = actors['adjudicator']
    round_binding = {}
    if task['kind'] == 'FORMAL':
        workspace = adj.get(path + '/comparison-rounds')
        freeze_path = path + '/comparison-rounds'
        freeze_body = {'snapshotIds': snapshots}
        task_revision = workspace['taskRevision']
        freeze_key = uuid4()
        assert adj.post(freeze_path, {**freeze_body, 'expectedTaskRevision': task_revision,
                                      'operationId': str(freeze_key)}, expected=(428,))['code'] == 'MISSING_IF_MATCH'
        frozen, first_headers, _ = adj.request('POST', freeze_path, freeze_body, task_revision, operation=freeze_key)
        replay, replay_headers, _ = adj.request('POST', freeze_path, freeze_body, task_revision, operation=freeze_key)
        assert replay == frozen and replay_headers['ETag'] == first_headers['ETag']
        assert adj.post(freeze_path, freeze_body, revision=task_revision, operation=uuid4(),
                        expected=(412,))['code'] == 'STALE_REVISION'
        assert adj.post(freeze_path, {'snapshotIds': snapshots[:1]}, revision=task_revision, operation=freeze_key,
                        expected=(409,))['code'] == 'IDEMPOTENCY_CONFLICT'
        round_binding = {'expectedComparisonRoundId': frozen['id']}
        comparison = adj.post(path + '/comparisons', {})
        assert len(comparison['submissions']) == 2
        actors['annotator_b'].get(path + '/snapshots/' + snapshots[0], expected=(404,))
    for element in first_payload['elements']:
        decision(adj, path, {'targetKind': 'ELEMENT', 'targetKey': element['segmentId'],
            'sourceSnapshotId': snapshots[0], 'sourceItemId': element['segmentId'], 'action': 'ADOPT',
            'reason': 'Acceptance fixture', **round_binding})
    decision(adj, path, {'targetKind': 'RELATION', 'sourceSnapshotId': snapshots[0],
        'sourceItemId': first_payload['relationNodes'][0]['id'], 'action': 'ADOPT',
        'reason': 'Acceptance fixture', **round_binding})
    reviewed = adj.get(path + '/adjudication-draft')
    if task['kind'] == 'FORMAL':
        issue = adj.post(path + '/review-issues', {'segVersionId': reviewed['segVersionId'],
            'objectRef': {'segmentId': first_payload['elements'][0]['segmentId']},
            'question': '核对合成文书的要素录入'}, operation=uuid4())
        adj.post('/review-issues/' + issue['id'] + '/opinion', {'opinion': '合成验收样本复核通过',
            'confirmedPerson': '合成验收复核人', 'evidence': '合成文书与标签对应'},
            revision=issue['revision'], operation=uuid4())
        reviewed = adj.get(path + '/adjudication-draft')
    graph_path = path + '/graph-confirmation'
    graph_body = {'reason': 'Checked graph against normalized expression',
                  'expectedSegVersionId': reviewed['segVersionId'], **round_binding}
    graph_revision = reviewed['revision']
    graph_key = uuid4()
    assert adj.post(graph_path, {**graph_body, 'expectedRevision': graph_revision}, operation=graph_key,
                    expected=(428,))['code'] == 'MISSING_IF_MATCH'
    confirmed, graph_headers, _ = adj.request('POST', graph_path, graph_body, graph_revision, operation=graph_key)
    replay, replay_headers, _ = adj.request('POST', graph_path, graph_body, graph_revision, operation=graph_key)
    assert replay == confirmed and replay_headers['ETag'] == graph_headers['ETag']
    assert adj.post(graph_path, graph_body, revision=graph_revision, operation=uuid4(),
                    expected=(412,))['code'] == 'STALE_REVISION'
    assert adj.post(graph_path, {**graph_body, 'reason': 'Different review'}, revision=graph_revision,
                    operation=graph_key, expected=(409,))['code'] == 'IDEMPOTENCY_CONFLICT'
    decision_draft = adj.get(path + '/adjudication-draft')
    finalized = adj.post(path + '/finalizations', {'segVersionId': decision_draft['segVersionId'],
        'graphConfirmed': True, **round_binding}, revision=decision_draft['revision'], operation=uuid4())
    sid = finalized['finalSnapshotId']
    if task['kind'] == 'DEMO':
        actors['creator'].post(path + '/demo/submit')
        prepared = adj.get(path)
        adj.post(path + '/demo-publications', {'segVersionId': prepared['activeSegId'],
            'graphConfirmed': True, 'reviewNote': 'Synthetic fixture reviewed for acceptance'},
            revision=prepared['demoPreparedRevision'], operation=uuid4())
        sid = adj.get(path)['publishedDemoId']
    bundle = adj.get(path + '/results/' + sid)
    assert bundle['valid'] is True and bundle['result']['offsetUnit'] == 'UNICODE_CODE_POINT'
    assert bundle['graph']['nodes'] and '<svg' in bundle['svg']
    exports = []
    for fmt in ('JSON', 'SVG'):
        export = adj.post(path + '/exports', {'snapshotId': sid, 'format': fmt}, expected=(201,), operation=uuid4())
        content = adj.get('/files/' + export['fileId'] + '/download', raw=True)
        assert hashlib.sha256(content).hexdigest() == export['contentHash']
        exports.append(export)
    denied = actors['admin'].get(path, expected=(404,))
    assert denied['code'] == 'NOT_FOUND' and 'documentTitle' not in denied
    return {'taskId': task['id'], 'snapshotId': sid, 'contentHash': bundle['result']['provenance']['contentHash'],
        'exports': exports, 'sourceSnapshot': snapshots[0],
        'decisionIds': [d['id'] for d in decision_draft['decisions']]}


def active_guide(actor):
    guide = actor.get('/guides/active')
    guide_id = guide.get('id') or guide.get('versionId') or guide.get('version', {}).get('id')
    assert guide_id, guide
    return guide_id


def run_flows(actors):
    guide_id = active_guide(actors['creator'])
    definition = next(item for item in actors['admin'].get('/admin/metric-definitions')
                      if item['versionCode'] == 'BOUNDARY_JACCARD_V1')
    # Confirms only an isolated disposable test database. Seed source remains PROPOSED.
    actors['admin'].post('/admin/metric-definitions/' + definition['id'] + '/confirm', {
        'approvalEvidence': 'Synthetic fixture on a disposable database only',
        'approvedBy': 'Integration test fixture', 'approvedOn': '2020-01-01'})
    text = '本院认为，甲😀𠀀已交付款项。乙应当返还。综上，支持甲的请求。'
    redaction = {'original': text.replace('已交付款项', '位于合成测试地址'),
        'scope': '合成文书的地址信息', 'note': '人工移除合成测试地址'}
    formal = create_task(actors, guide_id, text, 'FORMAL', 'Codex synthetic formal acceptance', redaction)
    formal_result = finish(actors, formal, unify(actors, formal, text, 3, definition['id']))
    for export in formal_result['exports']:
        content = actors['adjudicator'].get('/files/' + export['fileId'] + '/download', raw=True)
        assert redaction['original'].encode() not in content
        if export['format'] == 'JSON':
            metadata = json.loads(content)['documentRevision']['redaction']
            assert metadata['applied'] is True and metadata['scope'] == redaction['scope']
            assert metadata['note'] == redaction['note']
        else:
            entries = ElementTree.fromstring(content).findall('./{*}metadata/{*}entry')
            values = {entry.attrib['key']: entry.text for entry in entries}
            assert values['redactionApplied'] == 'true' and values['redactionScope'] == redaction['scope']
            assert values['redactionNote'] == redaction['note']
    formal_result['redactionEvidence'] = 'Original revision preserved; JSON and SVG scope verified'
    demo = create_task(actors, guide_id, text, 'DEMO', 'Codex synthetic demo acceptance')
    demo_result = finish(actors, demo, unify(actors, demo, text, 3))
    public_demos = actors['student_a'].get('/demo-samples')
    published = next(sample for sample in public_demos if sample['id'] == demo['id'])
    teacher = actors['adjudicator']
    activity = teacher.post('/activities', {'name': 'Codex synthetic teaching acceptance',
        'demoSnapshotId': published['publishedDemoId'],
        'memberIds': [actors['student_a'].user_id, actors['student_b'].user_id]}, expected=(201,), operation=uuid4())
    ap = '/activities/' + activity['id']
    answer = teacher.post(ap + '/answer-keys', {'publish': True, 'items': [
        {'itemKey': 'S1', 'dimension': 'ELEMENT_LABEL', 'expectedValue': {'labelCode': 'SF'}, 'enabled': True},
        {'itemKey': 'S2', 'dimension': 'ELEMENT_LABEL', 'expectedValue': {'labelCode': 'SM'}, 'enabled': True}]},
        expected=(201,), revision=activity['revision'], operation=uuid4())
    assert answer['state'] == 'PUBLISHED'
    learner = actors['student_a']
    learner.get(ap + '/answer-keys/current', expected=(403,))
    current = learner.get(ap + '/attempts/me')
    payload = {'schemaVersion': '1.0', 'elements': [{'segmentKey': f'S{i + 1}', 'labelCode': 'SF'} for i in range(3)], 'relationNodes': [], 'roots': []}
    seg_version_id = activity['standardSegVersionId']
    own_attempt = ap + '/attempts/me'
    attempt_body = {'payload': payload, 'segVersionId': seg_version_id}
    learner.request('PUT', own_attempt, {**attempt_body, 'expectedRevision': 0}, expected=(428,))
    saved = learner.request('PUT', own_attempt, attempt_body, revision=current['revision'])[0]
    learner.request('PUT', own_attempt, attempt_body, revision=current['revision'], expected=(412,))
    submit_path = ap + '/attempts/submit'
    submit_body = {'segVersionId': seg_version_id}
    submit_key = uuid4()
    learner.post(submit_path, {**submit_body, 'revision': saved['revision'], 'operationId': str(submit_key)},
                 expected=(428,))
    submitted = learner.post(submit_path, submit_body, revision=saved['revision'], operation=submit_key)
    assert learner.post(submit_path, submit_body, revision=saved['revision'], operation=submit_key) == submitted
    assert learner.post(submit_path, submit_body, revision=saved['revision'], operation=uuid4(),
                        expected=(412,))['code'] == 'STALE_REVISION'
    assert learner.post(submit_path, submit_body, revision=int(saved['revision']) + 1, operation=submit_key,
                        expected=(409,))['code'] == 'IDEMPOTENCY_CONFLICT'
    feedback = learner.get('/training-snapshots/' + submitted['snapshotId'] + '/feedback')
    assert sum(f.get('correct') is True for f in feedback) == 1 and len(feedback) == 2
    submitted_attempt = learner.get(ap + '/attempts/me')
    restarted = learner.post(ap + '/attempts/me/restart', revision=submitted_attempt['revision'],
                             operation=uuid4(), expected=(201,))
    assert restarted['submitted'] is False
    assert learner.get('/training-snapshots/' + submitted['snapshotId'] + '/feedback') == feedback
    assert learner.get('/training-snapshots/' + submitted['snapshotId'])['submitted'] is True
    summary = teacher.get(ap + '/summary')
    assert summary['submittedCount'] == 1
    assert next(r for r in summary['rows'] if r['learnerId'] == actors['student_b'].user_id).get('correct') is None
    return {'guideId': guide_id, 'formal': formal_result, 'demo': demo_result, 'activityId': activity['id'],
        'metricApproval': 'ISOLATED_TEST_FIXTURE_ONLY; project rule remains PROPOSED',
        'conditionChecks': {'graphConfirmation': '428 / 412 / 409 / original response and ETag',
                            'comparisonFreeze': '428 / 412 / 409 / original response and ETag',
                            'teachingAttempt': '428 / 412 / 409 / original submission response'}}


def benchmark(actors, guide_id):
    results = []
    actor = actors['annotator_a']
    for length, count, relations, depth in ((2000, 50, 30, 5), (10000, 200, 150, 20), (50000, 500, 300, 80)):
        text = ('甲😀𠀀，' * (length // 4 + 1))[:length]
        task = create_task(actors, guide_id, text, 'DEMO', f'Benchmark {length}/{count}/{relations}/{depth}')
        draft = unify(actors, task, text, count)
        path = '/tasks/' + task['id'] + '/drafts/me'
        payload = draft_payload(draft, relations, depth)
        start = time.perf_counter()
        saved = actor.request('PUT', path, payload, draft['revision'])[0]
        save_ms = (time.perf_counter() - start) * 1000
        actor.get(path)  # warm-up
        readings = []
        for _ in range(20):
            start = time.perf_counter()
            loaded = actor.get(path)
            readings.append((time.perf_counter() - start) * 1000)
            assert len(loaded['relationNodes']) == relations
        with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
            codes = list(pool.map(lambda _: actor.request('PUT', path, payload, saved['revision'], expected=(200, 412))[2], range(2)))
        assert sorted(codes) == [200, 412], codes
        results.append({'textCodePoints': length, 'segments': count, 'relations': relations, 'depth': depth,
            'readSamples': 20, 'saveMs': round(save_ms, 2), 'readP95Ms': round(sorted(readings)[math.ceil(.95 * len(readings)) - 1], 2),
            'readMeanMs': round(sum(readings) / len(readings), 2), 'concurrentWriters': 2, 'statuses': sorted(codes)})
    return results


def verify_recovery(actors, state):
    for kind in ('formal', 'demo'):
        item = state[kind]
        bundle = actors['adjudicator'].get('/tasks/' + item['taskId'] + '/results/' + item['snapshotId'])
        assert bundle['valid'] is True
        assert bundle['result']['provenance']['contentHash'] == item['contentHash']
        assert bundle['result']['provenance']['snapshotId'] == item['snapshotId']
        decisions = bundle['result']['provenance']['decisions']
        if 'decisionIds' in item:
            assert sorted(d['id'] for d in decisions) == sorted(item['decisionIds'])
        assert any(d.get('sourceSnapshotId') == item['sourceSnapshot'] for d in decisions)
        for export in item['exports']:
            content = actors['adjudicator'].get('/files/' + export['fileId'] + '/download', raw=True)
            assert hashlib.sha256(content).hexdigest() == export['contentHash']
    summary = actors['adjudicator'].get('/activities/' + state['activityId'] + '/summary')
    assert summary['submittedCount'] == 1
    return {'snapshots': 2, 'exportedFiles': 4, 'teachingSummary': 'preserved', 'status': 'PASS'}


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base-url', required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--benchmark', action='store_true')
    parser.add_argument('--recover-state', type=Path)
    parser.add_argument('--reuse-fixture', type=Path, help='Use a previous result on the same disposable server')
    parser.add_argument('--screenshots', type=Path, help='Write viewport screenshots when running the browser checks')
    parser.add_argument('--browser-url', help='Also exercise the Vue UI on this isolated server (Python Playwright)')
    parser.add_argument('--isolated-test-approval', action='store_true',
                        help='Permit synthetic formula approval only against a disposable local test server')
    args = parser.parse_args()
    if not args.recover_state and (
        not args.isolated_test_approval
        or urllib.parse.urlparse(args.base_url).hostname not in ('localhost', '127.0.0.1', '::1')
    ):
        parser.error('fixtures require a disposable local database and explicit --isolated-test-approval')
    actors = {name: Api(args.base_url, name) for name in ('admin', 'creator', 'annotator_a', 'annotator_b', 'adjudicator', 'student_a', 'student_b')}
    if args.recover_state:
        result = verify_recovery(actors, json.loads(args.recover_state.read_text(encoding='utf-8')))
    else:
        result = json.loads(args.reuse_fixture.read_text(encoding='utf-8')) if args.reuse_fixture else run_flows(actors)
        if args.browser_url:
            from verify_core_browser import verify
            verify(args.browser_url, actors, result, create_task, finish, args.screenshots)
        if args.benchmark:
            result['benchmark'] = benchmark(actors, active_guide(actors['creator']))
    args.output.write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding='utf-8')
    print(json.dumps(result, ensure_ascii=False, indent=2))
