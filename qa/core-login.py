"""Drive only a fresh headless browser against the disposable fixture."""
import os
import sys
from urllib.parse import urlsplit
from playwright.sync_api import sync_playwright

url = sys.stdin.readline().strip()
assert urlsplit(url).netloc == "127.0.0.1:18124"
with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path=os.getenv("SMARTTV_QA_CHROMIUM","/usr/bin/chromium"),
                                 args=["--disable-dev-shm-usage"])
    context = browser.new_context(service_workers="block")
    def local(route):
        parsed = urlsplit(route.request.url)
        if parsed.scheme == "http" and parsed.netloc in {"127.0.0.1:18124","127.0.0.1:38745"}:
            route.continue_()
        else:
            route.abort()
    context.route("**/*",local)
    page = context.new_page()
    page.goto(url)
    page.locator('input[type="password"]').wait_for(timeout=30000)
    page.locator('input[type="text"],input:not([type])').first.fill("qa-viewer")
    field = page.locator('input[type="password"]')
    field.fill(os.environ["SMARTTV_CORE_QA_PASSWORD"])
    field.press("Enter")
    page.wait_for_url("http://127.0.0.1:38745/callback?**",timeout=30000)
    assert "Press Back" in page.locator("body").inner_text()
    browser.close()
