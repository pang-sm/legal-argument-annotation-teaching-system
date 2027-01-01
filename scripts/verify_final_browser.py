"""Run against the loopback demo instance initialized by verify-api-flows.py."""
import argparse
import json
import os
from hashlib import sha256
from pathlib import Path
from urllib.parse import urlsplit
from uuid import uuid4
from xml.etree import ElementTree

from playwright.sync_api import expect, sync_playwright

TEXT = '甲😀已经付款。乙应当返还。'


def button(page, name):
    return page.get_by_role('button', name=name, exact=True)


def send(page, target, suffix, method='POST'):
    with page.expect_response(lambda r: r.request.method == method and r.url.endswith(suffix)) as sent:
        target.click()
    response = sent.value
    assert response.ok, (suffix, response.status, response.text()[:300])
    print(method, suffix, response.status)
    return response


def login(browser, base, name, errors):
    page = browser.new_page(base_url=base, viewport={'width': 1440, 'height': 900})
    page.set_default_timeout(30000)
    page.on('pageerror', lambda err: errors.append(str(err)))
    page.on('dialog', lambda dialog: dialog.accept())
    page.goto('/login')
    page.locator('#account').fill(name)
    page.locator('#password').fill(os.environ['LAWARG_TEST_PASSWORD'])
    send(page, page.locator('.auth-submit'), '/auth/login')
    page.wait_for_url(base + '/')
    assert read(page, '/auth/me')['loginName'] == name
    return page


def read(page, path):
    response = page.request.get('/api/v1' + path)
    assert response.ok, (path, response.status)
    return response.json()


def create(page):
    title = '合成验收 ' + uuid4().hex[:8]
    page.goto('/documents')
    page.get_by_placeholder('用于任务列表展示').fill(title)
    page.get_by_placeholder('也可以直接粘贴裁判文书正文').fill(TEXT)
    button(page, '导入并识别范围').click()
    limits = page.get_by_role('spinbutton')
    limits.first.fill('0')
    limits.last.fill(str(len(TEXT)))
    button(page, '确认该范围').click()
    page.get_by_label('任务名称').fill(title)
    page.get_by_label('指定裁定者').select_option(label='张老师')
    for name in ('标注员 A', '标注员 B'):
        page.locator('.member-row').filter(has_text=name).get_by_role('checkbox').check()
    task = send(page, button(page, '创建任务'), '/tasks').json()
    assert task['kind'] == 'FORMAL'
    return '/tasks/' + task['id']


def cut(page, path):
    page.goto(path + '/workbench')
    button(page, '在此段拆分').click()
    page.locator('.split-opt').first.click()
    expect(page.locator('.span-select')).to_have_count(2)
    send(page, button(page, '保存切割'), '/segmentation-proposals/me', 'PUT')
    send(page, button(page, '提交切割提案'), '/segmentation-proposals/me/submit')


def annotate(page, path, code):
    page.goto(path + '/workbench')
    button(page, '② 要素类型').click()
    for i, label in enumerate(('IS' if code == 'GF' else code, 'SM')):
        page.locator('button.seg-item').nth(i).click()
        page.locator(f'[data-label-code="{label}"]').click()
    button(page, '③ 关系标注').click()
    select = page.get_by_label('添加命题片段参数')
    select.select_option(index=1)
    expect(button(page, '提交独立结果')).to_be_disabled()
    select.select_option(index=2)
    if code == 'GF':
        expect(button(page, '添加 S 关系')).to_be_disabled()
        expect(page.locator('.builder-preview')).to_contain_text('IS')
        button(page, '② 要素类型').click()
        page.locator('button.seg-item').first.click()
        page.locator('[data-label-code="GF"]').click()
        button(page, '③ 关系标注').click()
    button(page, '添加 S 关系').click()
    send(page, button(page, '保存草稿'), '/drafts/me', 'PUT')
    send(page, button(page, '提交独立结果'), '/submissions')


def adjudicate(page, path):
    page.goto(path + '/adjudication')
    with page.expect_response(lambda r: r.url.endswith('/comparisons')) as comparison:
        send(page, page.get_by_test_id('freeze-comparison'), '/comparison-rounds')
    assert len(comparison.value.json()['submissions']) == 2
    assert read(page, path)['comparisonRoundState'] == 'FROZEN'
    def tab(name):
        page.get_by_role('tab', name=name).click()

    tab('要素裁定')
    rows = page.locator('tr[id^=adj-seg-row-]')
    expect(rows).to_have_count(2)
    reason = page.locator('#adj-reason-input')
    expect(rows.first).to_contain_text('SF')
    expect(rows.first).to_contain_text('GF')
    for i in range(2):
        note = f'合成验收：核对第 {i + 1} 段与来源原文'
        reason.fill(note)
        sent = send(page, rows.nth(i).get_by_role('button', name='采纳').first, '/decisions')
        payload = sent.request.post_data_json
        assert payload['reason'] == note and payload['targetKey'] == rows.nth(i).get_attribute('id').removeprefix('adj-seg-row-')
        expect(reason).to_have_value('')
    tab('关系裁定')
    reason.fill('合成验收：付款事实支持返还结论')
    send(page, button(page, '采纳子树').first, '/decisions')
    tab('专家复核')
    page.get_by_label('待复核问题').fill('合成测试：支持关系方向是否与原文一致？')
    send(page, button(page, '登记待复核事项'), '/review-issues')
    tab('图示与最终确认')
    finalize = button(page, '最终确认并生成结果')
    expect(page.locator('.rsp-blocker-note')).to_contain_text('专家复核')
    expect(finalize).to_be_disabled()
    tab('专家复核')
    page.get_by_label('复核意见', exact=True).fill('合成样例中关系方向一致')
    page.get_by_label('确认人说明').fill('模拟复核人（仅隔离测试）')
    page.get_by_placeholder('线下确认时间、文件或会议记录').fill('合成测试记录 P1 支持 P2')
    send(page, button(page, '登记复核意见'), '/opinion')
    tab('图示与最终确认')
    send(page, button(page, '确认已复核图示'), '/graph-confirmation')
    send(page, finalize, '/finalizations')
    expect(page.get_by_role('link', name='前往查看与导出')).to_be_visible()
    return read(page, path)['currentFinalId']


def exports(page, path, snapshot):
    page.goto(path + '/result')
    data = {}
    for fmt in ('JSON', 'SVG'):
        record = send(page, button(page, '导出 ' + fmt), '/exports').json()
        url = '/api/v1/files/' + record['fileId'] + '/download'
        expect(page.locator(f'a[href="{url}"]').first).to_be_attached()
        result = page.request.get(url)
        assert result.ok and sha256(result.body()).hexdigest() == record['contentHash']
        data[fmt] = result.body()
    doc = json.loads(data['JSON'])
    assert ''.join(seg['quote'] for seg in doc['segmentation']['segments']) == TEXT
    assert doc['expressions'] == ['S(P1, P2)']
    expect(page.locator('main')).to_contain_text(doc['expressions'][0])
    svg = ElementTree.fromstring(data['SVG'])
    meta = {e.attrib['key']: e.text for e in svg.findall('./{*}metadata/{*}entry')}
    assert meta['snapshotId'] == doc['provenance']['snapshotId'] == snapshot
    assert meta['contentHash'] == doc['provenance']['contentHash']
    assert meta['segVersionId'] == doc['segmentation']['segVersionId']


def rebuild(judge, author, path, snapshot):
    judge.goto(path + '/adjudication')
    judge.locator('summary', has_text='已冻结的 2 份来源').click()
    source = judge.locator('.round-strip-actions li').filter(has_text='标注员 A').first
    source.locator('summary', has_text='快照详情').click()
    judge.locator('#adj-reason-input').fill('合成验收：撤回需重新核对的第一份提交')
    send(judge, button(source, '判定来源失效'), '/withdrawal')
    expect(judge.locator('.round-strip-title')).to_contain_text('来源失效')
    blocked = read(judge, path)
    assert blocked['comparisonRoundState'] == 'BLOCKED' and not blocked.get('currentFinalId')
    judge.goto(path + '/result?snapshot=' + snapshot)
    expect(judge.get_by_text('历史失效 · 禁止导出')).to_be_visible()
    for fmt in ('JSON', 'SVG'):
        expect(button(judge, '导出 ' + fmt)).to_be_disabled()
    author.goto(path + '/workbench')
    button(author, '② 要素类型').click()
    author.locator('button.seg-item').first.click()
    author.locator('[data-label-code="SM"]').click()
    send(author, button(author, '保存草稿'), '/drafts/me', 'PUT')
    send(author, button(author, '提交独立结果'), '/submissions')
    judge.goto(path + '/adjudication')
    button(judge, '创建下一比较轮').click()
    send(judge, judge.get_by_test_id('freeze-comparison'), '/comparison-rounds')
    expect(judge.locator('.round-strip-title')).to_contain_text('比较轮 v2')
    expect(judge.locator('.round-strip-title')).to_contain_text('来源已冻结')
    assert read(judge, path)['comparisonRoundState'] == 'FROZEN'
    assert not read(judge, path + '/results/' + snapshot)['valid']
    print('Invalidation and rebuild passed')


def teach(teacher, student, early, demo_id):
    from verify_core_browser import submit_answers

    teacher.goto('/activities')
    teacher.get_by_placeholder('例如：劳务合同说理结构练习').fill('合成验收课堂 ' + uuid4().hex[:8])
    teacher.get_by_label('教学案例（已发布的 DEMO 示范）').select_option(demo_id)
    teacher.locator('.member-row').filter(has_text='陈同学').get_by_role('checkbox').check()
    teacher.locator('.member-row').filter(has_text='周同学').get_by_role('checkbox').check()
    activity = send(teacher, button(teacher, '创建活动'), '/activities').json()
    teacher.wait_for_url('**/activities/' + activity['id'])
    unscored = submit_answers(early, activity['id'])
    expect(unscored).to_contain_text('本次提交无绑定答案版本')
    student.goto('/attempt/' + activity['id'])
    student.get_by_label('S1 要素类型').select_option('SF')
    send(student, button(student, '保存草稿'), '/attempts/me', 'PUT')
    student.reload()
    expect(student.get_by_label('S1 要素类型')).to_have_value('SF')
    expect(student.locator('.feedback-expected')).to_have_count(0)
    teacher.get_by_label('S1 标准要素类型').select_option('SF')
    with teacher.expect_response(lambda r: r.request.method == 'POST' and
                                 r.url.endswith(('/answer-keys', '/publish'))) as published:
        button(teacher, '生成并发布新答案版本').click()
    assert published.value.ok
    early.reload()
    expect(unscored).to_contain_text('无可比较项目')
    expect(unscored.locator('.feedback-expected')).to_have_count(0)
    send(student, button(student, '确认提交'), '/attempts/submit')
    report = student.get_by_role('region', name='本次试标反馈')
    expect(report).to_contain_text('本次答案版本 v1')
    expect(report.locator('.feedback-expected')).to_contain_text('SF')
    teacher.reload()
    expect(teacher.locator('main')).to_contain_text('当前成员 2 人，已提交 2 人')
    assert read(teacher, '/activities/' + activity['id'] + '/summary')['submittedCount'] == 2
    print('Teaching feedback', activity['id'])


def run(browser, base, fixture):
    expect.set_options(timeout=20000)
    errors = []
    ordinary = login(browser, base, 'newuser', errors)
    expect(ordinary.locator('main')).to_contain_text('普通账号')
    ordinary.context.close()
    creator, a, b, judge = [login(browser, base, name, errors) for name in
                            ('creator', 'annotator_a', 'annotator_b', 'adjudicator')]
    path = create(creator)
    print(path)
    for page in (a, b):
        cut(page, path)
    judge.goto(path + '/adjudication')
    send(judge, button(judge, '登记一致性结果'), '/metrics')
    expect(judge.get_by_text('计算值', exact=False)).to_be_visible()
    send(judge, button(judge, '确认统一切割'), '/unified-segmentations')
    assert ''.join(seg['quote'] for seg in read(judge, path + '/unified-segments')) == TEXT
    annotate(a, path, 'SF')
    annotate(b, path, 'GF')
    snapshot = adjudicate(judge, path)
    exports(judge, path, snapshot)
    print('Final snapshot', snapshot)
    rebuild(judge, a, path, snapshot)
    teach(judge, login(browser, base, 'student_a', errors), login(browser, base, 'student_b', errors),
          fixture['demo']['taskId'])
    assert not errors, errors


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--browser-url', required=True)
    parser.add_argument('--fixture', type=Path, required=True)
    parser.add_argument('--isolated-test-approval', action='store_true', required=True)
    args = parser.parse_args()
    url = urlsplit(args.browser_url)
    if url.hostname not in ('127.0.0.1', 'localhost', '::1') or url.scheme != 'http':
        parser.error('Use only the isolated loopback demo server')
    with sync_playwright() as pw:
        chromium = pw.chromium.launch(channel=os.environ.get('LAWARG_BROWSER_CHANNEL'))
        try:
            run(chromium, args.browser_url.rstrip('/'), json.loads(args.fixture.read_text(encoding='utf-8')))
        finally:
            chromium.close()
