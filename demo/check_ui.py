"""Use only against a newly launched local demo. Changes mock data, including a period close."""
from playwright.sync_api import sync_playwright,expect
from pathlib import Path
import os,csv,datetime
out=Path(__file__).resolve().parent/'target'/'qa'
out.mkdir(exist_ok=True,parents=True)
with sync_playwright() as p:
    b=p.chromium.launch(executable_path=os.getenv('FINFLOW_CHROMIUM'),headless=True,args=['--no-sandbox','--disable-dev-shm-usage'])
    page=b.new_page(viewport={'width':1400,'height':1020},locale='zh-CN')
    page.set_default_timeout(4000)
    errors=[]
    page.on('pageerror',lambda e:errors.append(str(e)))
    page.on('console',lambda m:errors.append(m.text[:200]) if m.type=='error' else None)
    assert page.goto('http://127.0.0.1:18620/').status==200
    title='合肥财务调研住宿'
    dialog=page.locator('dialog')
    listing=page.locator('.requests tr').filter(has_text=title)
    def role(name):
        page.get_by_label('切换演示角色').select_option(name)
        expect(page.locator('.requests')).to_be_visible()
    def click(label):
        page.get_by_role('button',name=label).click()
    def submit():
        role('employee')
        click('发起报销')
        fields=dialog.locator('.fields input')
        fields.nth(0).fill(title)
        dialog.locator('select').select_option('HOTEL')
        fields.nth(2).fill('980.00')
        fields.nth(3).fill('2')
        fields.nth(4).fill('FF123456')
        click('提交申请')
        expect(listing).to_contain_text('待初审')
        expect(listing).to_contain_text('住宿超参考标准')
    def review(who,action,target):
        role(who)
        expect(page.locator('.money .big')).to_contain_text('12,827.40')
        listing.get_by_role('button',name='审批').click()
        dialog.locator('summary').click()
        expect(dialog).to_contain_text('超出 80.00 元')
        if who=='finance':
            expect(dialog).to_contain_text('经理通过')
            page.screenshot(path=out/'review.png')
        dialog.locator('textarea').fill('经核对，展会期间住宿有特殊审批依据')
        click(action)
        expect(listing).to_contain_text(target)
    try:
        expect(page.locator('.money .big')).to_contain_text('13,807.40')
        page.screenshot(path=out/'board.png',full_page=True)
        page.set_viewport_size(dict(width=390,height=844))
        page.screenshot(path=out/'mobile.png')
        assert page.evaluate('document.documentElement.scrollWidth') == 390
        page.set_viewport_size(dict(width=1400,height=1020))
        print('PASS dashboard, mobile width')
        submit()
        print('PASS employee, hotel threshold')
        review('manager','通过初审','待复核')
        print('PASS manager, reservation')
        review('finance','确认入账','已入账')
        print('PASS finance, journal timeline')
        expect(page.locator('.figures')).to_contain_text('12,564.50')
        expect(page.locator('.figures')).to_contain_text('4,608.10')
        click('查看对账')
        expect(dialog).to_contain_text('三方核对一致')
        assert dialog.inner_text().count('12,564.50')==3
        page.screenshot(path=out/'reconciliation.png')
        click('关闭')
        print('PASS reconciliation and balances')
        page.get_by_label('搜索申请').fill('FF123456')
        with page.expect_download() as download:
            click('导出')
        rows=list(csv.reader(open(download.value.path(),encoding='utf-8-sig')))
        assert len(rows)==2 and rows[1][6:9]==['980.00','FF123456','已入账'],rows
        print('PASS CSV filtered by invoice')
        click('调整预算')
        dialog.locator('input').fill('30500')
        dialog.locator('textarea').fill('部门经营计划调整')
        click('保存预算')
        expect(page.locator('.money .big')).to_contain_text('13,327.40')
        print('PASS budget edit')
        month=page.get_by_label('预算月份')
        prev=(datetime.date.fromisoformat(month.input_value()+'-01')-datetime.timedelta(days=1)).isoformat()[:7]
        month.evaluate("(el, val)=>{el.value=val; el.dispatchEvent(new Event('change'))}",prev)
        expect(page.locator('.money .big')).to_contain_text('18,415.50')
        click('查看对账')
        dialog.locator('textarea').fill('核对完成')
        click('确认月结并锁定')
        expect(page.locator('.money')).to_contain_text('已结账')
        expect(page.get_by_role('button',name='调整预算')).to_have_count(0)
        print('PASS previous period close')
        assert errors==[],errors
        print('PASS no browser errors')
    except Exception:
        print(page.locator('body').inner_text()[-780:],errors)
        page.screenshot(path=out/'fail.png')
        raise
    finally:
        b.close()
