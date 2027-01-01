"""Isolated acceptance only. Requires Python Playwright and psycopg2, plus the demo seed."""
import argparse
import os
from pathlib import Path
import runpy
from time import monotonic
from urllib.parse import urlsplit
from uuid import uuid4

import psycopg2
from playwright.sync_api import expect, sync_playwright

from verify_final_browser import button, login, send

api = runpy.run_path(str(Path(__file__).with_name("verify-api-flows.py")))
TEXT = "甲😀已付款。\n甲😀已付款。  乙应当返还。"


def check(browser, ui, base, db):
    actors = {name: api["Api"](base, name) for name in
              ("creator", "annotator_a", "annotator_b", "adjudicator")}
    guide = api["active_guide"](actors["creator"])
    errors = []
    a, other, b = [login(browser, ui, name, errors)
                   for name in ("annotator_a", "annotator_a", "annotator_b")]

    def create(kind):
        task = api["create_task"](actors, guide, TEXT, kind, "隔离并发回归 " + uuid4().hex[:8])
        return "/tasks/" + task["id"]

    def rows(path):
        db.execute("""select u.login_name, v.revision, v.state, count(s.id),
                       string_agg(s.quote_text, '' order by s.ordinal)
                       from segmentation_version v join user_account u on u.id=v.owner_id
                       join segment s on s.seg_version_id=v.id
                       where v.task_id=%s and v.kind='PROPOSAL'
                       group by u.login_name, v.id order by u.login_name""", (path.split("/")[-1],))
        result = db.fetchall()
        assert all(r[-1] == TEXT for r in result), result
        return [r[:-1] for r in result]

    def edit(page, path):
        page.goto(path + "/workbench")
        button(page, "在此段拆分").click()
        page.locator(".split-opt").first.click()
        expect(page.locator(".span-select")).to_have_count(2)

    suffix = "/segmentation-proposals/me"
    path = create("FORMAL")
    for page in (a, other, b):
        edit(page, path)
    # Release only after both windows of A and the independent B have sent first-save requests.
    held, statuses = [], []
    for page in (a, other, b):
        page.route("**" + suffix, lambda route: held.append(route) if route.request.method == "PUT"
                   else route.continue_())
        page.on("response", lambda r: statuses.append(r.status) if r.request.method == "PUT"
                and r.url.endswith(suffix) else None)
        button(page, "保存切割").evaluate("el => { el.click(); el.click() }")
    end = monotonic() + 10
    while len(held) < 3 and monotonic() < end:
        a.wait_for_timeout(50)
    assert len(held) == 3
    for route in held:
        route.continue_()
    end = monotonic() + 15
    while len(statuses) < 3 and monotonic() < end:
        a.wait_for_timeout(50)
    assert sorted(statuses) == [200, 200, 412], statuses
    for page in (a, other, b):
        page.unroute("**" + suffix)
    assert rows(path) == [("annotator_a", 1, "DRAFT", 2), ("annotator_b", 1, "DRAFT", 2)]
    print("concurrent first saves and double click", statuses, rows(path))
    loser = a if a.locator(".proposal-save-error").count() else other
    loser.evaluate("window.dispatchEvent(new Event('focus'))")
    expect(loser.get_by_text("切割提案已更新", exact=False)).to_be_visible()
    expect(loser.locator(".span-select")).to_have_count(2)
    expect(button(loser, "保存切割")).to_be_disabled()

    path = create("DEMO")
    edit(a, path)
    a.context.set_offline(True)
    button(a, "保存切割").click()
    expect(a.locator(".proposal-save-error")).to_be_visible()
    assert rows(path) == []
    a.context.set_offline(False)
    expect(a.locator(".span-select")).to_have_count(2)
    send(a, button(a, "保存切割"), suffix, "PUT")
    assert rows(path) == [("annotator_a", 1, "DRAFT", 2)]
    print("offline and recovered", rows(path))

    # Commit on the server, then lose the reply. Replaying the original operation must be safe.
    keys = []

    def lose(route):
        keys.append(route.request.headers["idempotency-key"])
        assert route.fetch().ok
        route.abort("failed")

    a.route("**" + suffix + "/submit", lose, times=1)
    button(a, "提交切割提案").click()
    expect(a.locator(".wb-save-status")).to_contain_text("提交结果待确认")
    assert rows(path) == [("annotator_a", 2, "SUBMITTED", 2)]
    with a.expect_response(lambda r: r.url.endswith(path)):
        a.evaluate("window.dispatchEvent(new Event('focus'))")
    replay = send(a, button(a, "提交切割提案"), suffix + "/submit")
    assert keys == [replay.request.headers["idempotency-key"]]
    db.execute("select count(*) from operation_receipt where scope_id=%s and operation_id=%s",
               (path.split("/")[-1], keys[0]))
    assert db.fetchone() == (1,) and rows(path) == [("annotator_a", 2, "SUBMITTED", 2)]
    print("lost reply and replay", rows(path))

    path = create("DEMO")
    edit(a, path)
    creator = actors["creator"]
    creator.request("PATCH", path + "/members", {"annotatorIds": [actors["annotator_b"].user_id]},
                    revision=creator.get(path)["revision"], operation=uuid4())
    a.evaluate("document.dispatchEvent(new Event('visibilitychange'))")
    expect(a.get_by_text("访问权限已变化", exact=False)).to_be_visible()
    expect(button(a, "保存切割")).to_be_disabled()
    expect(a.locator(".span-select")).to_have_count(2)
    actors["annotator_a"].request("PUT", path + suffix, {"spans": [{"startCp": 0, "endCp": len(TEXT)}]},
                                     revision=0, expected=(403, 404))
    db.execute("select user_id::text from task_member where task_id=%s and member_kind='ANNOTATOR' "
               "and ended_at is null", (path.split("/")[-1],))
    assert db.fetchall() == [(actors["annotator_b"].user_id,)] and rows(path) == []
    print("revoked write blocked, draft preserved")

    path = create("DEMO")
    edit(a, path)
    # Exercise the actual client timer without changing production timeouts.
    pending = []
    a.route("**" + suffix, lambda r: pending.append(r) if r.request.method == "PUT" else r.continue_())
    start = monotonic()
    button(a, "保存切割").click()
    expect(a.locator(".proposal-save-error")).to_contain_text("超时", timeout=75000)
    assert monotonic() - start >= 59 and len(pending) == 1 and rows(path) == []
    pending[0].abort("timedout")
    a.unroute("**" + suffix)
    send(a, button(a, "保存切割"), suffix, "PUT")
    assert rows(path) == [("annotator_a", 1, "DRAFT", 2)]
    print("60s timeout and manual retry", rows(path))
    assert not errors, errors


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", required=True)
    parser.add_argument("--browser-url", required=True)
    parser.add_argument("--isolated-test-approval", action="store_true", required=True)
    args = parser.parse_args()
    for address in (args.base_url, args.browser_url):
        url = urlsplit(address)
        if url.scheme != "http" or url.hostname not in ("127.0.0.1", "localhost", "::1"):
            parser.error("Use only an isolated loopback server")
    conn = psycopg2.connect(host="127.0.0.1", port=int(os.environ["PGPORT"]),
                            user=os.environ["LAWARG_DB_USER"], password=os.environ["LAWARG_DB_PASSWORD"],
                            dbname=os.environ["PGDATABASE"])
    conn.set_session(readonly=True, autocommit=True)
    try:
        with sync_playwright() as pw, conn.cursor() as cursor:
            chromium = pw.chromium.launch(channel=os.environ.get("LAWARG_BROWSER_CHANNEL"))
            try:
                check(chromium, args.browser_url.rstrip("/"), args.base_url, cursor)
            finally:
                chromium.close()
    finally:
        conn.close()
