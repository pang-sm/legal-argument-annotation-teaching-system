"""Browser extension for verify-api-flows.py, using its isolated HTTP fixtures."""
import os
from urllib.parse import urlsplit
from uuid import uuid4

from playwright.sync_api import expect, sync_playwright


def page_for(browser, base, actor, on_dialog=None):
    context = browser.new_context(base_url=base)
    name, value = actor.cookie.split('=', 1)
    context.add_cookies([{'name': name, 'value': value, 'url': base}])
    page = context.new_page()
    page.on('dialog', on_dialog or (lambda dialog: dialog.accept()))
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
        actor.post(own + '/submit', revision=saved['revision'], operation=uuid4())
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
    teacher.goto(path)
    trained = teacher.get_by_label('选择学员账号')
    expect(trained.locator('option', has_text='培训标注员').first).to_be_attached()
    annotator_id = actors['annotator_b'].user_id
    trained.select_option(annotator_id)
    with teacher.expect_response(lambda r: r.url.endswith('/members') and r.request.method == 'PATCH') as added:
        teacher.get_by_role('button', name='加入活动').click()
    assert added.value.ok, added.value.text()
    assert any(member['userId'] == annotator_id and member['eligibility'] == 'TRAINED_ANNOTATOR'
               for member in added.value.json()['members'])
    trainee = page_for(browser, base, actors['annotator_b'])
    trainee.goto(path)
    expect(trainee.get_by_role('link', name='进入独立试标')).to_be_visible()
    trainee.goto('/attempt/' + activity_id)
    trainee_save = trainee.get_by_role('button', name='保存草稿')
    expect(trainee_save).to_be_visible()
    with trainee.expect_response(lambda r: r.url.endswith('/attempts/me') and r.request.method == 'PUT') as saved:
        trainee_save.click()
    assert saved.value.ok, saved.value.text()
    trainee.context.close()

    def publish(label):
        teacher.goto(path)
        teacher.get_by_label('S1 标准要素类型').select_option(label)
        with teacher.expect_response(lambda r: (r.url.endswith('/answer-keys') or r.url.endswith('/publish')) and r.request.method == 'POST') as sent:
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
    draft = actor.get(path + '/adjudication-draft')
    actor.post(path + '/decisions', {'targetKind': 'ELEMENT', 'targetKey': segment, 'action': 'RELABEL',
                                     'newValue': {'labelCode': 'SM'}, 'reason': 'Browser archive fixture',
                                     'segVersionId': draft['segVersionId'],
                                     'expectedComparisonRoundId': snapshot['provenance']['comparisonRound']['id']},
               revision=draft['revision'], operation=uuid4())
    page.reload()
    expect(export).to_be_disabled()
    expect(page.get_by_role('button', name='导出 SVG')).to_be_disabled()
    expect(page.get_by_role('button', name='最终版 历史失效', exact=False)).to_be_visible()
    actor.post(path + '/exports', {'snapshotId': sid, 'format': 'JSON'},
               expected=(409,), operation=uuid4())
    draft = actor.get(path + '/adjudication-draft')
    actor.post(path + '/graph-confirmation', {'reason': 'Reviewed revised synthetic graph',
               'expectedSegVersionId': draft['segVersionId'],
               'expectedComparisonRoundId': snapshot['provenance']['comparisonRound']['id']},
               revision=draft['revision'], operation=uuid4())
    revised = actor.get(path + '/adjudication-draft')
    replacement = actor.post(path + '/finalizations', {'segVersionId': revised['segVersionId'], 'graphConfirmed': True,
                              'expectedComparisonRoundId': snapshot['provenance']['comparisonRound']['id']},
                             revision=revised['revision'], operation=uuid4())['finalSnapshotId']
    assert actor.get(path + '/results/' + sid)['result']['validity']['replacementSnapshotId'] == replacement
    page.reload()
    page.get_by_role('button', name='查阅替代版本').click()
    expect(export).to_be_enabled()


def protect_edits(browser, base, actors, task):
    path = '/tasks/' + task['id']
    workbench = page_for(browser, base, actors['annotator_a'])
    workbench.goto(path + '/workbench')
    workbench.get_by_role('button', name='关系标注').first.click()
    submit = workbench.get_by_role('button', name='提交独立结果')
    expect(submit).to_be_enabled()
    workbench.get_by_label('添加命题片段参数').select_option(index=1)
    expect(submit).to_be_disabled()
    expect(submit).to_have_attribute('title', '关系尚未添加，请在关系标注中添加关系或移除全部参数')
    workbench.context.close()

    prompts = []
    logouts = []

    def cancel(dialog):
        prompts.append(dialog.type)
        dialog.dismiss()

    reviewer = page_for(browser, base, actors['adjudicator'], cancel)
    reviewer.on('request', lambda request: logouts.append(request.method)
                if request.url.endswith('/auth/logout') else None)
    reviewer.goto(path + '/adjudication')
    review = reviewer.get_by_role('tab', name='专家复核')
    review.click()
    reviewer.get_by_label('待复核问题').fill('合成复核问题')
    with reviewer.expect_response(lambda r: r.url.endswith('/review-issues') and r.request.method == 'POST') as saved:
        reviewer.get_by_role('button', name='登记待复核事项').click()
    assert saved.value.ok
    opinion = reviewer.get_by_label('复核意见', exact=True)
    opinion.fill('尚未提交的合成意见')
    reviewer.get_by_role('tab', name='要素裁定').click()
    review.click()
    expect(opinion).to_have_value('尚未提交的合成意见')
    reviewer.locator('a.brand').click()
    reviewer.get_by_role('button', name='退出登录').click()
    expect(opinion).to_have_value('尚未提交的合成意见')
    assert prompts == ['confirm', 'confirm'] and not logouts, (prompts, logouts)
    assert reviewer.request.get('/api/v1/auth/me').ok
    with reviewer.expect_event('dialog'):
        reviewer.evaluate('() => { location.reload() }')
    expect(opinion).to_have_value('尚未提交的合成意见')
    with reviewer.expect_event('dialog'):
        reviewer.close(run_before_unload=True)
    expect(opinion).to_have_value('尚未提交的合成意见')
    assert prompts[2:] == ['beforeunload', 'beforeunload'], prompts
    reviewer.context.close()


def manage_roles(browser, base, actors):
    context = browser.new_context(base_url=base)
    applicant = context.new_page()
    applicant.goto('/login')
    login = 'browser_' + uuid4().hex[:10]
    display = '合成申请 ' + login
    applicant.get_by_role('button', name='注册账号').click()
    applicant.get_by_label('账号', exact=True).fill(login)
    applicant.get_by_label('显示名称').fill(display)
    password = uuid4().hex
    applicant.get_by_label('密码', exact=True).fill(password)
    applicant.get_by_label('确认密码', exact=True).fill(password)
    with applicant.expect_response(lambda r: r.url.endswith('/auth/register')) as registered:
        applicant.get_by_role('button', name='创建普通账号').click()
    assert registered.value.ok, registered.value.text()
    applicant.get_by_label('密码', exact=True).fill(password)
    applicant.get_by_role('button', name='登录系统').click()
    applicant.get_by_label('申请角色').select_option('STUDENT')
    applicant.get_by_label('申请理由').fill('合成课程验收')
    with applicant.expect_response(lambda r: r.url.endswith('/role-applications') and r.request.method == 'POST') as submitted:
        applicant.get_by_role('button', name='提交申请').click()
    assert submitted.value.ok, submitted.value.text()

    admin = page_for(browser, base, actors['admin'])
    admin.goto('/admin/users')
    pending = admin.get_by_role('row').filter(has_text=display)
    with admin.expect_response(lambda r: r.url.endswith('/decision')) as decided:
        pending.get_by_role('button', name='批准', exact=True).click()
    assert decided.value.ok, decided.value.text()
    admin.get_by_label('申请状态').select_option('APPROVED')
    expect(admin.get_by_role('heading', name='角色审批历史')).to_be_visible()
    expect(admin.get_by_role('row').filter(has_text=display).filter(has_text='合成课程验收')).to_be_visible()
    admin.get_by_label('账号或姓名').fill(login)
    admin.get_by_role('button', name='查询', exact=True).click()
    account = admin.get_by_role('row').filter(has_text=login).filter(has=admin.get_by_role('button', name='配置角色'))
    account.get_by_role('button', name='配置角色').click()
    account.get_by_role('checkbox', name='标注员', exact=True).check()
    with admin.expect_response(lambda r: r.url.endswith('/roles') and r.request.method == 'PATCH') as configured:
        account.get_by_role('button', name='保存角色变更').click()
    assert configured.value.ok, configured.value.text()

    profile = applicant.request.get('/api/v1/auth/me')
    assert sorted(profile.json()['roles']) == ['ANNOTATOR', 'STUDENT']
    with applicant.expect_response(lambda r: r.url.endswith('/auth/logout')) as logged_out:
        applicant.get_by_role('button', name='退出登录').click()
    assert logged_out.value.ok and applicant.request.get('/api/v1/auth/me').status == 401
    expect(admin.get_by_role('row').filter(has_text=display).filter(has_text='合成课程验收')).to_be_visible()
    context.close()
    admin.context.close()


def activate_guide(browser, base, actors, task, original_id):
    admin = page_for(browser, base, actors['admin'])
    admin.goto('/admin/guides')
    admin.get_by_role('button', name='导入指南源文件').click()
    code = 'browser-' + uuid4().hex[:12]
    admin.locator('input[type=file]').set_input_files({
        'name': 'synthetic-guide.txt', 'mimeType': 'text/plain',
        'buffer': f'合成验收指南 {code}\n范围、切割、要素类型、关系、图示、裁定及教学，仅供测试。'.encode()
    })
    with admin.expect_response(lambda r: r.url.endswith('/guides/import-preview') and r.request.method == 'POST') as preview:
        admin.get_by_role('button', name='预览原文').click()
    assert preview.value.ok
    admin.get_by_label('版次编号').fill(code)
    admin.get_by_role('checkbox', name='我已对照源文件核对版次、章节、标签和关系规则').check()
    with admin.expect_response(lambda r: r.url.endswith('/guides') and r.request.method == 'POST') as registration:
        admin.get_by_role('button', name='登记草稿').click()
    assert registration.value.status == 201, registration.value.text()
    row = admin.get_by_role('row').filter(has_text=code)
    with admin.expect_response(lambda r: r.url.endswith('/activate') and r.request.method == 'POST') as activation:
        row.get_by_role('button', name='启用', exact=True).click()
    assert activation.value.ok
    admin.get_by_label('状态').select_option('ACTIVE')
    expect(row).to_contain_text('当前生效')
    versions = actors['admin'].get('/guides')['items']
    assert [v['versionCode'] for v in versions if v['state'] == 'ACTIVE'] == [code]
    assert actors['creator'].get('/tasks/' + task['id'])['guideVersionId'] == original_id
    assert len(actors['creator'].get('/guides/' + original_id)['labels']) == 15


def capture_viewports(browser, base, actors, state, directory):
    directory.mkdir(parents=True, exist_ok=True)
    targets = {
        'login': (None, '/login'),
        'welcome': (None, '/welcome'),
        'admin': ('admin', '/admin/users'),
        'creator': ('creator', '/documents'),
        'annotator': ('annotator_a', '/tasks/' + state['formal']['taskId'] + '/workbench'),
        'adjudicator': ('adjudicator', '/tasks/' + state['formal']['taskId'] + '/adjudication'),
        'teacher': ('adjudicator', '/activities/' + state['activityId']),
        'student': ('student_a', '/attempt/' + state['activityId']),
    }
    for width, height in ((1920, 1080), (1440, 900), (1366, 768), (1280, 800), (1024, 768), (390, 844)):
        for name, (actor, path) in targets.items():
            page = page_for(browser, base, actors[actor]) if actor else browser.new_page(base_url=base)
            errors = []
            page.on('pageerror', lambda error: errors.append(str(error)))
            page.set_viewport_size({'width': width, 'height': height})
            page.goto(path)
            expect(page.locator('h1')).to_be_visible()
            assert urlsplit(page.url).path == path, page.url
            page.wait_for_load_state('networkidle')
            assert not errors, (name, errors)
            assert page.locator('html').evaluate('(e) => e.scrollWidth <= e.clientWidth + 1'), (name, width)
            if name in ('login', 'welcome'):
                nav = page.locator('nav button')
                expect(nav).to_have_count(4)
                assert nav.evaluate_all('''buttons => buttons.every((button, index) => {
                    const rect = button.getBoundingClientRect()
                    return button.scrollWidth <= button.clientWidth + 1 && rect.top >= 0
                        && rect.bottom <= innerHeight && rect.height < 65
                        && (!index || buttons[index - 1].getBoundingClientRect().right <= rect.left)
                })'''), (name, width)
                page.locator('h1').evaluate('el => Promise.all(el.getAnimations({subtree:true})'
                                            '.filter(a => Number.isFinite(a.effect.getTiming().iterations))'
                                            '.map(a => a.finished))')
            page.screenshot(path=str(directory / f'{name}-{width}x{height}.png'))
            page.context.close()


def verify(base, actors, state, create_task, finish, screenshot_dir=None):
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(channel=os.environ.get('LAWARG_BROWSER_CHANNEL'))
        try:
            teacher = page_for(browser, base, actors['adjudicator'])
            guide = actors['creator'].get('/guides/active')
            active_id = guide.get('id') or guide['versionId']
            task = adjudicate(teacher, actors, active_id, create_task)
            teaching(browser, base, teacher, actors, state['activityId'])
            draft = actors['annotator_a'].get('/tasks/' + task['id'] + '/drafts/me')
            archive(teacher, actors['adjudicator'], finish(actors, task, draft))
            protect_edits(browser, base, actors, task)
            state['browserProtection'] = 'Pending relation, review tabs, route, logout, reload and close'
            manage_roles(browser, base, actors)
            state['browserManagement'] = 'Registration, role application, approval, role assignment, logout and retained application'
            activate_guide(browser, base, actors, task, active_id)
            if screenshot_dir:
                capture_viewports(browser, base, actors, state, screenshot_dir)
        finally:
            browser.close()
