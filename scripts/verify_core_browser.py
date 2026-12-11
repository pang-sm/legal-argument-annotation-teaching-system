"""Browser extension for verify-api-flows.py, using its isolated HTTP fixtures."""
import os
from uuid import uuid4

from playwright.sync_api import expect, sync_playwright


def page_for(browser, base, actor):
    context = browser.new_context(base_url=base)
    name, value = actor.cookie.split('=', 1)
    context.add_cookies([{'name': name, 'value': value, 'url': base}])
    page = context.new_page()
    page.on('dialog', lambda dialog: dialog.accept())
    return page


def adjudicate(page, actors, guide, create_task):
    text = '𠀀😀，甲乙。' * 5
    task = create_task(actors, guide, text, 'FORMAL', 'Unicode boundary browser fixture')
    path = '/tasks/' + task['id']
    common = list(range(2, 26, 2))
    proposal_ids = []
    for who, ends in [('annotator_a', common), ('annotator_b', common[1:])]:
        actor = actors[who]
        bounds = [0, *ends, len(text)]
        spans = [{'startCp': a, 'endCp': b} for a, b in zip(bounds, bounds[1:])]
        own = path + '/segmentation-proposals/me'
        saved = actor.request('PUT', own, {'spans': spans}, actor.get(own)['revision'])[0]
        actor.post(path + '/segmentation-proposals/submit', {'operationId': str(uuid4())},
                   revision=saved['revision'])
        proposal_ids.append(saved['segVersionId'])
    page.goto(path + '/adjudication')
    panel = page.get_by_test_id('boundary-comparison')
    expect(panel).to_be_visible()
    assert ''.join(panel.locator('.source-run').all_text_contents()) == text
    expect(panel.locator('[data-boundary="2"]')).to_contain_text('分歧')
    expect(panel.locator('[data-boundary="4"]')).to_contain_text('一致')
    panel.get_by_label('新增边界码点').fill('1')
    panel.get_by_role('button', name='添加边界').click()
    page.get_by_role('button', name='登记一致性结果').click()
    expect(page.get_by_text('计算值', exact=False)).to_be_visible()
    with page.expect_response(lambda r: r.url.endswith('/unified-segmentations') and r.request.method == 'POST') as sent:
        page.get_by_role('button', name='确认统一切割', exact=True).click()
    assert sent.value.ok
    assert set(sent.value.request.post_data_json['proposalIds']) == set(proposal_ids)
    segments = actors['adjudicator'].get(path + '/unified-segments')
    assert segments[0]['quote'] == text[0] and ''.join(s['quote'] for s in segments) == text

    # A replacement uses a fresh metric bound to the currently active cut and shows read-only advice.
    page.get_by_role('tab', name='统一切割').click()
    panel.get_by_label('新增边界码点').fill(str(len(text) - 1))
    panel.get_by_role('button', name='添加边界').click()
    page.get_by_role('button', name='登记一致性结果').click()
    expect(page.get_by_text('计算值', exact=False)).to_be_visible()
    with page.expect_response(lambda r: r.url.endswith('/unified-segmentations') and r.request.method == 'POST') as replacement:
        page.get_by_role('button', name='确认统一切割', exact=True).click()
    assert replacement.value.ok
    new_id = replacement.value.json()['unifiedId']
    assert new_id != sent.value.json()['unifiedId']
    page.get_by_role('tab', name='统一切割').click()
    page.get_by_text('查看切割版本迁移建议').click()
    page.get_by_role('button', name='查询区间建议').click()
    expect(page.get_by_role('cell', name='拆分', exact=True)).to_be_visible()
    expect(page.get_by_role('cell', name='区间相同', exact=True).first).to_be_visible()
    assert actors['adjudicator'].get(path)['activeSegId'] == new_id
    return task


def submit_answers(page, activity_id):
    page.goto('/attempt/' + activity_id)
    label = page.get_by_label('S1 要素类型')
    expect(label).to_be_visible()
    assert page.locator('.feedback-expected').count() == 0
    label.select_option('SF')
    with page.expect_response(lambda r: r.request.method == 'PUT' and r.url.endswith('/attempts/me')) as saved:
        page.get_by_role('button', name='保存草稿').click()
    assert saved.value.ok
    page.get_by_role('button', name='确认提交').click()
    return page.get_by_role('region', name='本次试标反馈')


def teaching(browser, base, teacher, actors, existing_activity_id):
    owner = actors['adjudicator']
    source = owner.get('/activities/' + existing_activity_id)
    activity = owner.post('/activities', {
        'name': 'Answer history browser fixture', 'demoSnapshotId': source['demoFinalSnapshotId'],
        'memberIds': [actors['student_a'].user_id, actors['student_b'].user_id]}, expected=(201,), operation=uuid4())
    activity_id = activity['id']
    path = '/activities/' + activity_id
    def publish(label):
        teacher.goto(path)
        teacher.get_by_label('S1 标准要素类型').select_option(label)
        with teacher.expect_response(lambda r: r.url.endswith('/publish') and r.request.method == 'POST') as sent:
            teacher.get_by_role('button', name='生成并发布新答案版本').click()
        assert sent.value.ok

    publish('SF')
    first = page_for(browser, base, actors['student_a'])
    report = submit_answers(first, activity_id)
    expect(report).to_contain_text('本次答案版本 v1')
    original = report.locator('.feedback-expected').all_text_contents()
    expect(report.locator('.feedback-expected')).to_contain_text('SF')

    publish('IS')
    second = page_for(browser, base, actors['student_b'])
    newer = submit_answers(second, activity_id)
    expect(newer).to_contain_text('本次答案版本 v2')
    expect(newer.locator('.feedback-expected')).to_contain_text('IS')
    expect(newer.locator('.feedback-explanation')).to_be_visible()
    link = newer.get_by_role('link', name='查阅指南', exact=False)
    expect(link).to_have_attribute('href', '/guide?version=' + source['guideVersionId'] + '#guide-non-proposition')
    link.click()
    expect(second.locator('#guide-non-proposition h2')).to_contain_text('4.1')
    first.reload()
    expect(report).to_contain_text('本次答案版本 v1')
    assert original == report.locator('.feedback-expected').all_text_contents()
    teacher.goto(path)
    table = teacher.get_by_role('table', name='当前成员')
    expect(table.get_by_role('cell', name='v1', exact=True)).to_be_visible()
    expect(table.get_by_role('cell', name='v2', exact=True)).to_be_visible()
    table.locator('summary').last.click()
    expect(table.get_by_text('标准：', exact=False).last).to_be_visible()
    table.get_by_label('关联到教学笔记').last.check()
    teacher.get_by_label('教学笔记内容').fill('合成验收笔记')
    with teacher.expect_response(lambda r: r.url.endswith('/notes') and r.request.method == 'POST') as sent:
        teacher.get_by_role('button', name='记录', exact=True).click()
    assert sent.value.status == 201, sent.value.text()
    expect(teacher.get_by_text('合成验收笔记', exact=False)).to_contain_text('关联反馈')


def archive(page, actor, result):
    path = '/tasks/' + result['taskId']
    sid = result['snapshotId']
    page.goto(path + '/result?snapshot=' + sid)
    export = page.get_by_role('button', name='导出 JSON')
    expect(export).to_be_enabled()
    snapshot = actor.get(path + '/results/' + sid)['result']
    decision_ids = {d['id'] for d in snapshot['provenance']['decisions']}
    assert set(result['decisionIds']).issubset(decision_ids)
    segment = snapshot['elements'][0]['segmentId']
    actor.post(path + '/decisions', {'targetKind': 'ELEMENT', 'targetKey': segment, 'action': 'RELABEL',
                                     'newValue': {'labelCode': 'SM'}, 'reason': 'Browser archive fixture',
                                     'expectedComparisonRoundId': snapshot['provenance']['comparisonRound']['id']})
    page.reload()
    expect(export).to_be_disabled()
    expect(page.get_by_role('button', name='导出 SVG')).to_be_disabled()
    expect(page.get_by_role('button', name='最终版 历史失效', exact=False)).to_be_visible()
    actor.post(path + '/exports', {'snapshotId': sid, 'format': 'JSON', 'operationId': str(uuid4())},
               expected=(409,))
    draft = actor.get(path + '/adjudication-draft')
    actor.post(path + '/graph-confirmation', {'reason': 'Reviewed revised synthetic graph',
               'expectedRevision': draft['revision'], 'expectedSegVersionId': draft['segVersionId']})
    revised = actor.get(path + '/adjudication-draft')
    replacement = actor.post(path + '/finalizations', {'draftRevision': revised['revision'],
                             'graphConfirmed': True, 'operationId': str(uuid4())})['finalSnapshotId']
    assert actor.get(path + '/results/' + sid)['result']['validity']['replacementSnapshotId'] == replacement
    page.reload()
    page.get_by_role('button', name='查阅替代版本').click()
    expect(export).to_be_enabled()


def activate_guide(browser, base, actors, task, original_id):
    admin = page_for(browser, base, actors['admin'])
    admin.goto('/admin/guides')
    admin.get_by_role('button', name='基于当前版本登记新版本').click()
    code = 'browser-' + uuid4().hex[:12]
    admin.get_by_label('版次编号').fill(code)
    with admin.expect_response(lambda r: r.url.endswith('/activate') and r.request.method == 'POST') as activation:
        admin.get_by_role('button', name='登记并启用').click()
    assert activation.value.ok
    row = admin.get_by_role('row').filter(has_text=code)
    expect(row).to_contain_text('当前生效')
    versions = actors['admin'].get('/guides')
    assert [v['versionCode'] for v in versions if v['state'] == 'ACTIVE'] == [code]
    assert actors['creator'].get('/tasks/' + task['id'])['guideVersionId'] == original_id
    assert len(actors['creator'].get('/guides/' + original_id)['labels']) == 15


def verify(base, actors, state, create_task, finish):
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(channel=os.environ.get('LAWARG_BROWSER_CHANNEL'))
        try:
            teacher = page_for(browser, base, actors['adjudicator'])
            task = adjudicate(teacher, actors, state['guideId'], create_task)
            teaching(browser, base, teacher, actors, state['activityId'])
            draft = actors['annotator_a'].get('/tasks/' + task['id'] + '/drafts/me')
            archive(teacher, actors['adjudicator'], finish(actors, task, draft))
            activate_guide(browser, base, actors, task, state['guideId'])
        finally:
            browser.close()
