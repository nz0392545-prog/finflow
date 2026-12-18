package vip.eladmin.system.finflow;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.*;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.function.Predicate;

/**
 * FinFlow — one transaction per budget/claim mutation. Both ELADMIN and the local
 * demonstration run this class. Caller identity never comes from the request body.
 */
public final class FinFlowService {
    public static final class Actor {
        final long id, department;
        final String name;
        final boolean submit;
        final Predicate<Long> manage, audit, budget;

        public Actor(long id, String name, long department, boolean submit,
                     Predicate<Long> manage, Predicate<Long> audit, Predicate<Long> budget) {
            this.id = id;
            this.name = name;
            this.department = department;
            this.submit = submit;
            this.manage = manage;
            this.audit = audit;
            this.budget = budget;
        }

        boolean reviews(long dept) {
            return manage.test(dept) || audit.test(dept);
        }
        boolean seesDept(long dept) {
            return department == dept || reviews(dept) || budget.test(dept);
        }
    }

    public static final class Rule extends RuntimeException {
        public Rule(String message) { super(message); }
    }

    private final JdbcTemplate db;
    private final TransactionTemplate write, snapshot;
    private final Clock clock;

    public FinFlowService(DataSource source) {
        this(source, Clock.system(ZoneId.of("Asia/Shanghai")));
    }

    FinFlowService(DataSource source, Clock clock) {
        this.clock = clock;
        db = new JdbcTemplate(source);
        DataSourceTransactionManager tx = new DataSourceTransactionManager(source);
        write = new TransactionTemplate(tx);
        write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        snapshot = new TransactionTemplate(tx);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        snapshot.setReadOnly(true);
    }

    static Map<String,Object> map(Object... pairs) {
        Map<String,Object> out = new LinkedHashMap<>();
        for (int i=0; i<pairs.length; i+=2) out.put((String)pairs[i],pairs[i+1]);
        return out;
    }

    static void check(boolean ok,String complaint) {
        if (!ok) throw new Rule(complaint);
    }

    static String text(Map<String,String> p,String key,int len) {
        String v = p.get(key);
        v = v == null ? "" : v.trim();
        check(!v.isEmpty() && v.length()<=len && !v.matches("(?s).*\\p{Cntrl}.*"),"请检查必填项及文字长度（"+key+"）");
        return v;
    }

    static long number(String s) {
        check(s != null && s.matches("[0-9]{1,18}"),"数字参数无效");
        return Long.parseLong(s);
    }

    static long value(Map<String,Object> row,String key) {
        return ((Number)row.get(key)).longValue();
    }

    static long fen(String yuan) {
        check(yuan!=null && yuan.matches("[0-9]{1,9}(\\.[0-9]{1,2})?"),"金额最多九位整数、两位小数");
        long f = new BigDecimal(yuan).movePointRight(2).longValueExact();
        check(f>0,"金额必须大于零");
        return f;
    }

    static String period(String s) {
        check(s!=null && s.matches("20\\d{2}-(0[1-9]|1[0-2])"),"预算月份格式应为 YYYY-MM");
        return s;
    }

    void enabled(long dept) {
        check(db.queryForObject("SELECT COUNT(*) FROM sys_dept WHERE dept_id=? AND enabled=1",
                Integer.class,dept)==1,"部门不存在或已停用");
    }

    private void event(Actor u,long dept,String month,String claim,String type,String note,
                       long quota,long hold,long used) {
        db.update("INSERT INTO ff_event(dept_id,period_key,claim_id,actor_id,actor_name,event_type,memo,"+
                "delta_limit,delta_reserved,delta_spent) VALUES(?,?,?,?,?,?,?,?,?,?)",
                dept,month,claim,u.id,u.name,type,note,quota,hold,used);
    }

    /** revision 0 creates a budget. Every change requires the revision seen by the operator. */
    public Map<String,Object> setBudget(Actor u,Map<String,String> p) {
        long dept = number(p.get("dept"));
        check(u.budget.test(dept),"无权调整该部门预算");
        long amount=fen(p.get("amount")), rev=number(p.get("revision"));
        String month=period(p.get("period")), memo=text(p,"memo",200);
        try {
            return write.execute(tx -> {
                enabled(dept);
                long previous=0;
                if (rev==0) {
                    db.update("INSERT INTO ff_budget(dept_id,period_key,ceiling) VALUES(?,?,?)",dept,month,amount);
                } else {
                    List<Map<String,Object>> rows=db.queryForList(
                            "SELECT ceiling,reserved,spent,revision,closed_flag FROM ff_budget WHERE dept_id=? AND period_key=? FOR UPDATE",dept,month);
                    check(!rows.isEmpty() && value(rows.get(0),"revision")==rev,"预算已变化，请刷新后再试");
                    Map<String,Object> b=rows.get(0);
                    check(value(b,"closed_flag")==0,"该月已结账，不能调整预算");
                    previous=value(b,"ceiling");
                    check(amount!=previous,"预算未变化");
                    check(amount>=value(b,"reserved")+value(b,"spent"),"新额度不能低于已入账与占用之和");
                    db.update("UPDATE ff_budget SET ceiling=?,revision=revision+1 WHERE dept_id=? AND period_key=?",amount,dept,month);
                }
                event(u,dept,month,null,"BUDGET",memo,amount-previous,0,0);
                return map("revision",rev+1);
            });
        } catch (DuplicateKeyException e) {
            throw new Rule("本月预算已建立，请刷新后调整");
        }
    }

    private static final class Request {
        final String key,invoice,category,day,month,purpose,flag;
        final long amount,units;
        Request(Map<String,String> p,Clock clock) {
            key=text(p,"key",64);
            check(key.matches("[a-z0-9-]{12,64}"),"提交标识无效");
            invoice=text(p,"invoice",48).toUpperCase(Locale.ROOT).replaceAll("[ -]","");
            check(invoice.matches("[A-Z0-9]{6,32}"),"票据号需为 6 至 32 位字母或数字");
            category=text(p,"category",16);
            amount=fen(p.get("amount"));
            units=number(p.get("units"));
            check(units>=1 && units<=999,"数量需为 1 至 999 的整数");
            day=text(p,"day",10);
            try {
                LocalDate date=LocalDate.parse(day);
                check(!date.isAfter(LocalDate.now(clock)),"费用日期不能晚于今天");
                month=period(YearMonth.from(date).toString());
            } catch (DateTimeParseException e) { throw new Rule("费用日期无效"); }
            purpose=text(p,"purpose",160);
            flag=Policy.review(category,amount,units);
        }

        void compare(Map<String,Object> old) {
            check(invoice.equals(old.get("invoice_no")) && category.equals(old.get("category"))
                && day.equals(old.get("expense_day")) && purpose.equals(old.get("purpose"))
                && amount==value(old,"amount") && units==value(old,"units"),"提交标识已用于其他内容，请重新发起");
        }
    }

    private Map<String,Object> replay(Actor u,Request a) {
        List<Map<String,Object>> rows=db.queryForList("SELECT * FROM ff_claim WHERE owner_id=? AND request_key=?",u.id,a.key);
        if (rows.isEmpty()) return null;
        a.compare(rows.get(0));
        return map("id",rows.get(0).get("claim_id"),"replayed",true);
    }

    public Map<String,Object> submit(Actor u,Map<String,String> p) {
        check(u.submit && u.department>0,"无提交权限或缺少所属部门");
        Request a=new Request(p,clock);
        long dept=u.department;
        try {
            return write.execute(tx -> {
                enabled(dept);
                Map<String,Object> existing=replay(u,a);
                if (existing!=null) return existing;
                int count=db.update("UPDATE ff_budget SET reserved=reserved+?,revision=revision+1 "+
                        "WHERE dept_id=? AND period_key=? AND closed_flag=0 AND ceiling-reserved-spent>=?",a.amount,dept,a.month,a.amount);
                if (count!=1) {
                    // A concurrent first submission may have consumed the last available fen.
                    existing=replay(u,a);
                    if(existing!=null) return existing;
                    throw new Rule("费用所属月份未设预算、已结账或可用额度不足，请联系财务");
                }
                String id=UUID.randomUUID().toString();
                db.update("INSERT INTO ff_claim(claim_id,dept_id,period_key,owner_id,owner_name,request_key,invoice_no,"+
                        "active_invoice,category,amount,units,expense_day,purpose,flag_note,stage) "+
                        "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,'MANAGER')",
                        id,dept,a.month,u.id,u.name,a.key,a.invoice,a.invoice,a.category,a.amount,a.units,a.day,a.purpose,a.flag);
                event(u,dept,a.month,id,"SUBMIT","提交申请，预占预算",0,a.amount,0);
                return map("id",id,"replayed",false);
            });
        } catch (DuplicateKeyException e) {
            // The entire failed transaction (including the reservation) has rolled back.
            Map<String,Object> existing=replay(u,a);
            if(existing!=null) return existing;
            throw new Rule("该票据已报销或正在审核，请核对票据号");
        }
    }

    private boolean mayReview(Actor u,Map<String,Object> c) {
        long dept=value(c,"dept_id");
        if (u.id==value(c,"owner_id")) return false;
        if ("MANAGER".equals(c.get("stage"))) return u.manage.test(dept);
        return "FINANCE".equals(c.get("stage")) && u.audit.test(dept) && c.get("manager_id")!=null
                && u.id!=value(c,"manager_id");
    }

    private boolean mayWithdraw(Actor u,Map<String,Object> c) {
        return u.id==value(c,"owner_id") && ("MANAGER".equals(c.get("stage")) || "FINANCE".equals(c.get("stage")));
    }

    private Map<String,Object> claim(Actor u,String id,boolean lock) {
        List<Map<String,Object>> rows=db.queryForList("SELECT * FROM ff_claim WHERE claim_id=?"+(lock?" FOR UPDATE":""),id);
        check(!rows.isEmpty(),"申请不存在或不可见");
        Map<String,Object> c=rows.get(0);
        check(value(c,"owner_id")==u.id || u.reviews(value(c,"dept_id")),"申请不存在或不可见");
        return c;
    }

    public Map<String,Object> decide(Actor u,Map<String,String> p) {
        String id=text(p,"id",36),action=text(p,"action",12),expected=text(p,"stage",16);
        check(Arrays.asList("APPROVE","REJECT","WITHDRAW").contains(action),"审批动作无效");
        return write.execute(tx -> {
            Map<String,Object> c=claim(u,id,true);
            long dept=value(c,"dept_id"),amount=value(c,"amount");
            String month=(String)c.get("period_key");
            check(expected.equals(c.get("stage")),"申请状态已变化，请刷新");
            boolean withdraw="WITHDRAW".equals(action), approve="APPROVE".equals(action);
            check(withdraw ? mayWithdraw(u,c) : mayReview(u,c),"无权处理，申请人和两级审批人必须不同，已结束单据不能重复处理");
            String memo=withdraw?"申请人撤回":text(p,"memo",200);
            boolean initial=approve && "MANAGER".equals(expected);
            String next=withdraw?"WITHDRAWN":!approve?"REJECTED":initial?"FINANCE":"BOOKED";
            long delta=initial?0:-amount,spent="BOOKED".equals(next)?amount:0;
            if (!initial) {
                int changed=db.update("UPDATE ff_budget SET reserved=reserved-?,spent=spent+?,revision=revision+1 "+
                        "WHERE dept_id=? AND period_key=? AND closed_flag=0 AND reserved>=?",amount,spent,dept,month,amount);
                check(changed==1,"预算占用不一致，请先对账");
            }
            db.update("UPDATE ff_claim SET stage=?,manager_id=?,active_invoice=? WHERE claim_id=?",
                    next,initial?Long.valueOf(u.id):c.get("manager_id"),approve?c.get("invoice_no"):null,id);
            event(u,dept,month,id,initial?"MANAGER_OK":next,memo,0,delta,spent);
            return map("id",id,"stage",next,"owner",c.get("owner_id"));
        });
    }

    public Map<String,Object> detail(Actor u,String id) {
        return snapshot.execute(tx -> {
            Map<String,Object> c=claim(u,id,false);
            return map("events",db.queryForList("SELECT actor_name,event_type,memo,delta_reserved,delta_spent,"+
                    "CAST(occurred_at AS CHAR(23)) AS stamp FROM ff_event WHERE claim_id=? ORDER BY seq",id),
                    "checks",Policy.evidence((String)c.get("category"),value(c,"amount"),value(c,"units")));
        });
    }

    private Map<String,Object> reconcile(long dept,String month,Map<String,Object> b) {
        // Reconcile three independently calculated balances: budget, history and live claims.
        Map<String,Object> journal=db.queryForMap("SELECT COALESCE(SUM(delta_limit),0) AS quota,"+
            "COALESCE(SUM(delta_reserved),0) AS held, COALESCE(SUM(delta_spent),0) AS used_sum "+
            "FROM ff_event WHERE dept_id=? AND period_key=?",dept,month);
        Map<String,Object> facts=db.queryForMap("SELECT COALESCE(SUM(CASE WHEN stage IN ('MANAGER','FINANCE') "+
            "THEN amount ELSE 0 END),0) AS held,COALESCE(SUM(CASE WHEN stage='BOOKED' THEN amount ELSE 0 END),0) AS used_sum "+
            "FROM ff_claim WHERE dept_id=? AND period_key=?",dept,month);
        boolean balanced=value(b,"ceiling")==value(journal,"quota")
            && value(b,"reserved")==value(journal,"held") && value(b,"reserved")==value(facts,"held")
            && value(b,"spent")==value(journal,"used_sum") && value(b,"spent")==value(facts,"used_sum");
        return map("ok",balanced,"journal",journal,"claims",facts);
    }

    /** A one-way period close, serialized against reservations and budget adjustments. */
    public Map<String,Object> settle(Actor u,Map<String,String> p) {
        long dept=number(p.get("dept")), revision=number(p.get("revision"));
        String month=period(p.get("period")), memo=text(p,"memo",200);
        check(u.audit.test(dept) && u.budget.test(dept),"月结需要同一部门的财务复核和预算调整权限");
        check(month.compareTo(YearMonth.now(clock).toString())<0,"只可结算已结束的月份");
        return write.execute(tx -> {
            enabled(dept);
            List<Map<String,Object>> rows=db.queryForList("SELECT ceiling,reserved,spent,revision,closed_flag "+
                    "FROM ff_budget WHERE dept_id=? AND period_key=? FOR UPDATE",dept,month);
            check(!rows.isEmpty(),"当月未设置预算");
            Map<String,Object> b=rows.get(0);
            check(value(b,"closed_flag")==0,"该月已结账");
            check(value(b,"revision")==revision,"预算已变化，请刷新后重新核对");
            check(value(b,"reserved")==0,"仍有申请待处理，暂不能结账");
            check(Boolean.TRUE.equals(reconcile(dept,month,b).get("ok")),"对账存在差异，暂不能结账");
            db.update("UPDATE ff_budget SET closed_flag=1,revision=revision+1 WHERE dept_id=? AND period_key=?",dept,month);
            event(u,dept,month,null,"CLOSE",memo,0,0,0);
            return map("closed",true,"revision",revision+1);
        });
    }

    public Map<String,Object> board(Actor u,String period, long selected) {
        String month=period==null || period.isEmpty()?YearMonth.now(clock).toString():period(period);
        return snapshot.execute(tx -> {
            List<Map<String,Object>> departments=db.queryForList(
                    "SELECT dept_id,name FROM sys_dept WHERE enabled=1 ORDER BY dept_id");
            departments.removeIf(d -> !u.seesDept(value(d,"dept_id")));
            check(!departments.isEmpty(),"账号没有可用部门");
            long home=departments.stream().anyMatch(d -> value(d,"dept_id")==u.department)
                    ?u.department:value(departments.get(0),"dept_id");
            long dept=selected==0?home:selected;
            check(departments.stream().anyMatch(d -> value(d,"dept_id")==dept),"无权查看该部门");
            boolean reviews=u.reviews(dept);
            boolean summary=reviews||u.budget.test(dept);
            List<Map<String,Object>> list=db.queryForList("SELECT claim_id,owner_id,owner_name,manager_id,dept_id,"+
                    "expense_day,category,units,purpose,amount,stage,flag_note,invoice_no FROM ff_claim "+
                    "WHERE dept_id=? AND period_key=?"+(reviews?"":" AND owner_id=?")+
                    " ORDER BY created_at DESC,claim_id DESC",
                    reviews?new Object[]{dept,month}:new Object[]{dept,month,u.id});
            for(Map<String,Object> c:list) {
                c.put("can_review",mayReview(u,c));
                c.put("can_withdraw",mayWithdraw(u,c));
                c.put("mine",value(c,"owner_id")==u.id);
                c.remove("manager_id");
                c.remove("owner_id");
            }
            Map<String,Object> out=map("name",u.name,"today",LocalDate.now(clock).toString(),"period",month,
                    "dept",dept,"departments",departments,"submit",u.department==dept && u.submit,
                    "manage",u.manage.test(dept),"audit",u.audit.test(dept),"adjust",u.budget.test(dept),
                    "claims",list,"categories",Policy.categories(),"summary",summary);
            if(summary) {
                List<Map<String,Object>> budgets=db.queryForList(
                    "SELECT ceiling,reserved,spent,revision,closed_flag FROM ff_budget WHERE dept_id=? AND period_key=?",dept,month);
                Map<String,Object> b=budgets.isEmpty()?map("ceiling",0,"reserved",0,"spent",0,"revision",0,"closed_flag",0):budgets.get(0);
                out.put("budget",b);
                out.put("reconcile",reconcile(dept,month,b));
                out.put("mayClose",u.audit.test(dept) && u.budget.test(dept) && value(b,"revision")>0
                        && value(b,"closed_flag")==0 && month.compareTo(YearMonth.now(clock).toString())<0);
                out.put("closing",db.queryForList("SELECT actor_name,memo,CAST(occurred_at AS CHAR(23)) AS stamp "+
                        "FROM ff_event WHERE dept_id=? AND period_key=? AND event_type='CLOSE'",dept,month));
                out.put("changes",db.queryForList("SELECT actor_name,memo,delta_limit,CAST(occurred_at AS CHAR(23)) AS stamp "+
                        "FROM ff_event WHERE dept_id=? AND period_key=? AND event_type='BUDGET' ORDER BY seq DESC",dept,month));
            }
            return out;
        });
    }
}
