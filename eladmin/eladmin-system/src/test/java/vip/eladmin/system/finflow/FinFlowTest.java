package vip.eladmin.system.finflow;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import static org.junit.jupiter.api.Assertions.*;
import static vip.eladmin.system.finflow.FinFlowService.*;

/** Real SQL and transaction boundaries. Each test has its own in-memory database. */
class FinFlowTest {
    private FinFlowService service;
    private JdbcTemplate db;
    private final Actor staff=person(1,2,false,false);
    private final Actor boss=person(2,2,true,false);
    private final Actor auditor=person(3,7,false,true);
    private static final String MONTH="2026-04";
    private static Actor person(long id,long dept,boolean manage,boolean finance) {
        return new Actor(id,"职员"+id,dept,true,d->manage && d==dept,d->finance,d->finance);
    }
    private static Map<String,String> input(String... args) {
        Map<String,String> m=new HashMap<>();
        for(int i=0;i<args.length;i+=2) m.put(args[i],args[i+1]);
        return m;
    }
    private Map<String,String> form(int i,String amount) {
        return input("key","request-key-"+i,"invoice","INV000"+i,"amount",amount,
                "day","2026-04-01","purpose","合肥出差","category","HOTEL","units","1");
    }
    private Map<String,String> budget(String limit,String rev) {
        return input("period",MONTH,"dept","2","memo","季度计划","amount",limit,"revision",rev);
    }
    private String submit(int i,String amount) {return (String)service.submit(staff,form(i,amount)).get("id");}
    private void decide(Actor u,String id,String stage,String action) {
        service.decide(u,input("id",id,"stage",stage,"action",action,"memo","核实凭证"));
    }
    private int count(String query) {return db.queryForObject(query,Integer.class);}
    private void balance(long held,long spent) {
        assertEquals(held,count("SELECT reserved FROM ff_budget"));
        assertEquals(spent,count("SELECT spent FROM ff_budget"));
        assertEquals(true,((Map<?,?>)service.board(boss,MONTH,2).get("reconcile")).get("ok"));
    }

    @BeforeEach void setup() {
        DriverManagerDataSource ds=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+
                ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=15000","sa","");
        db=new JdbcTemplate(ds);
        db.execute("CREATE TABLE sys_dept(dept_id BIGINT PRIMARY KEY,name VARCHAR(40),enabled INTEGER)");
        db.execute("INSERT INTO sys_dept VALUES (2,'产品部',1),(7,'财务部',1)");
        ResourceDatabasePopulator sql=new ResourceDatabasePopulator(new FileSystemResource("../../sql/finflow.sql"));
        sql.setSqlScriptEncoding("UTF-8");
        sql.execute(ds);
        service=new FinFlowService(ds,Clock.fixed(Instant.parse("2026-04-30T00:00:00Z"),ZoneOffset.UTC));
        service.setBudget(auditor,budget("1000.00","0"));
    }
    @Test void threePeopleAndExactCents() {
        String id=submit(1,"88.01");
        balance(8801,0);
        decide(boss,id,"MANAGER","APPROVE");
        balance(8801,0);
        decide(auditor,id,"FINANCE","APPROVE");
        balance(0,8801);
        assertEquals(3,((List<?>)service.detail(staff,id).get("events")).size());
        assertThrows(Rule.class,()->decide(staff,id,"BOOKED","WITHDRAW"));
        assertThrows(Rule.class,()->submitWithSameInvoice());
    }
    private void submitWithSameInvoice() {
        Map<String,String> f=form(77,"1");
        f.put("invoice","inv-0001");
        service.submit(staff,f);
    }
    @Test void withdrawAfterFirstApprovalReleasesButPreservesHistory() {
        String id=submit(1,"101");
        decide(boss,id,"MANAGER","APPROVE");
        decide(staff,id,"FINANCE","WITHDRAW");
        balance(0,0);
        submitWithSameInvoice();
        balance(100,0);
        assertEquals(2,count("SELECT COUNT(*) FROM ff_claim"));
    }
    @Test void rejectionAtBothStages() {
        decide(boss,submit(1,"10"),"MANAGER","REJECT");
        String id=submit(2,"30");
        decide(boss,id,"MANAGER","APPROVE");
        decide(auditor,id,"FINANCE","REJECT");
        balance(0,0);
    }
    @Test void roleSeparationAndRowVisibility() {
        String id=submit(1,"42");
        Actor peer=person(13,2,false,false);
        Actor remote=person(5,7,true,false);
        assertTrue(((List<?>)service.board(peer,MONTH,2).get("claims")).isEmpty());
        assertNull(service.board(staff,MONTH,2).get("budget"));
        assertThrows(Rule.class,()->service.detail(peer,id));
        assertThrows(Rule.class,()->service.board(remote,MONTH,2));
        assertThrows(Rule.class,()->decide(remote,id,"MANAGER","APPROVE"));
        assertThrows(Rule.class,()->decide(person(1,2,true,true),id,"MANAGER","APPROVE"));
        assertThrows(Rule.class,()->decide(auditor,id,"FINANCE","APPROVE"));
        assertThrows(Rule.class,()->decide(peer,id,"MANAGER","WITHDRAW"));
        decide(boss,id,"MANAGER","APPROVE");
        assertThrows(Rule.class,()->decide(person(2,2,true,true),id,"FINANCE","APPROVE"));
        balance(4200,0);
    }
    @Test void invoiceConflictRollsBackReservation() {
        submit(1,"900");
        assertThrows(Rule.class,this::submitWithSameInvoice);
        balance(90000,0);
        assertEquals(2,count("SELECT COUNT(*) FROM ff_event"));
    }
    @Test void replayNeverReusesDifferentContent() {
        String id=submit(1,"999");
        assertEquals(id,submit(1,"999.00"));
        assertThrows(Rule.class,()->submit(1,"8"));
        balance(99900,0);
    }
    @Test void inputChecksAndMonthIsolation() {
        for(String s:Arrays.asList("0","-1","4.001","3e2","1000.01","9999999999","NaN"))
            assertThrows(Rule.class,()->submit(1,s));
        for(String d:Arrays.asList("2026-03-01","2026-04-31","2026-05-01")) {
            Map<String,String> f=form(1,"12");
            f.put("day",d);
            assertThrows(Rule.class,()->service.submit(staff,f));
        }
        balance(0,0);
    }
    @Test void quotaChangesRespectHoldsRevisionAndPermissions() {
        submit(1,"300");
        assertThrows(Rule.class,()->service.setBudget(staff,budget("500","2")));
        assertThrows(Rule.class,()->service.setBudget(auditor,budget("500","1")));
        assertThrows(Rule.class,()->service.setBudget(auditor,budget("299.99","2")));
        service.setBudget(auditor,budget("300","2"));
        assertThrows(Rule.class,()->submit(2,"0.01"));
        balance(30000,0);
    }
    @Test void ruleBoundaries() {
        assertEquals("",Policy.review("HOTEL",90000,2));
        assertTrue(Policy.review("HOTEL",90001,2).contains("住宿"));
        assertTrue(Policy.review("MEAL",10001,1).contains("餐费"));
        assertTrue(Policy.review("OFFICE",200000,1).contains("大额"));
    }
    @Test void reconciliationDetectsMismatch() {
        submit(1,"42");
        db.update("UPDATE ff_budget SET reserved=reserved+1");
        assertEquals(false,((Map<?,?>)service.board(boss,MONTH,2).get("reconcile")).get("ok"));
    }
    @Test void ledgerFailureRollsBackClaimAndBalance() {
        db.execute("ALTER TABLE ff_event ADD CONSTRAINT intentional_failure CHECK (event_type <> 'SUBMIT')");
        assertThrows(org.springframework.dao.DataAccessException.class,()->submit(1,"45.52"));
        assertEquals(0,count("SELECT COUNT(*) FROM ff_claim"));
        balance(0,0);
    }

    interface Task {String run(int i);}
    private List<String> parallel(int n,Task task) throws Exception {
        ExecutorService pool=Executors.newFixedThreadPool(n);
        CyclicBarrier start=new CyclicBarrier(n);
        List<Future<String>> jobs=new ArrayList<>();
        try {
            for(int i=0;i<n;i++) {
                int index=i;
                jobs.add(pool.submit(()->{
                    start.await(20,TimeUnit.SECONDS);
                    try {return task.run(index);} catch(Rule e) {return null;}
                }));
            }
            List<String> ok=new ArrayList<>();
            for(Future<String> f:jobs) {
                String s=f.get(40,TimeUnit.SECONDS);
                if(s!=null) ok.add(s);
            }
            return ok;
        } finally {pool.shutdownNow();}
    }
    @Test void twentyRequestsCannotOverspend() throws Exception {
        assertEquals(10,parallel(20,i->submit(i,"100")).size());
        balance(100000,0);
    }
    @Test void concurrentIdenticalRequestsReturnOneId() throws Exception {
        List<String> ids=parallel(12,i->submit(1,"1000"));
        assertEquals(12,ids.size());
        assertEquals(1,new HashSet<>(ids).size());
        balance(100000,0);
    }
    @Test void concurrentReviewBooksOnce() throws Exception {
        String id=submit(1,"230.75");
        decide(boss,id,"MANAGER","APPROVE");
        assertEquals(1,parallel(10,i->{decide(auditor,id,"FINANCE","APPROVE");return "ok";}).size());
        balance(0,23075);
        assertEquals(1,count("SELECT COUNT(*) FROM ff_event WHERE event_type='BOOKED'"));
    }

    private Map<String,String> priorBudget() {
        Map<String,String> b=budget("500.00","0");
        b.put("period","2026-03");
        service.setBudget(auditor,b);
        b.put("revision","1");
        b.put("memo","核对单据和预算，完成月结");
        return b;
    }
    private String priorClaim() {
        Map<String,String> f=form(19,"100.51");
        f.put("day","2026-03-23");
        return (String)service.submit(staff,f).get("id");
    }
    @Test void closeRequiresFinishedBalancedMonthAndAuthority() {
        assertThrows(Rule.class,()->service.settle(auditor,budget("1000","1")));
        Map<String,String> close=priorBudget();
        assertThrows(Rule.class,()->service.settle(boss,close));
        String id=priorClaim();
        close.put("revision","2");
        assertThrows(Rule.class,()->service.settle(auditor,close));
        decide(boss,id,"MANAGER","APPROVE");
        decide(auditor,id,"FINANCE","APPROVE");
        assertThrows(Rule.class,()->service.settle(auditor,close)); // stale
        close.put("revision","3");
        db.update("UPDATE ff_event SET delta_spent=delta_spent-1 WHERE event_type='BOOKED'");
        assertThrows(Rule.class,()->service.settle(auditor,close));
        assertEquals(0,count("SELECT SUM(closed_flag) FROM ff_budget"));
    }
    @Test void closedMonthForbidsLateExpensesAndBudgetChanges() {
        Map<String,String> close=priorBudget();
        assertEquals(true,service.settle(auditor,close).get("closed"));
        close.put("revision","2");
        close.put("amount","600");
        assertThrows(Rule.class,()->service.setBudget(auditor,close));
        assertThrows(Rule.class,()->service.settle(auditor,close));
        assertThrows(Rule.class,this::priorClaim);
        assertEquals(1,count("SELECT COUNT(*) FROM ff_event WHERE event_type='CLOSE'"));
        submit(22,"10");
    }
    @Test void lateSubmissionAndCloseAreMutuallyExclusive() throws Exception {
        Map<String,String> close=priorBudget();
        List<String> ok=parallel(2,i->{
            if(i==0) {service.settle(auditor,close); return "close";}
            return priorClaim();
        });
        assertEquals(1,ok.size());
        assertEquals(ok.contains("close")?1:0,count("SELECT SUM(closed_flag) FROM ff_budget"));
        assertEquals(ok.contains("close")?0:10051,count("SELECT SUM(reserved) FROM ff_budget"));
    }
}
