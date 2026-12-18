package vip.eladmin.demo;

import com.alibaba.fastjson2.JSON;
import com.sun.net.httpserver.*;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import vip.eladmin.system.finflow.FinFlowService;
import vip.eladmin.system.finflow.FinFlowService.Actor;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.Executors;

/** Isolated local workshop. No ELADMIN credentials or network data sources are used. */
public final class LocalDemo {
    static final Actor employee=new Actor(11,"林澄",2,true,d->false,d->false,d->false);
    static final Actor colleague=new Actor(12,"陈宇",2,true,d->false,d->false,d->false);
    static final Actor boss=new Actor(21,"陆明",2,false,d->d==2,d->false,d->false);
    static final Actor finance=new Actor(31,"周妍",2,false,d->false,d->true,d->true);
    static final ZoneId ZONE=ZoneId.of("Asia/Shanghai");
    static final String host="127.0.0.1:18620";
    final FinFlowService app;
    int serial=0;

    LocalDemo() {
        DriverManagerDataSource ds=new DriverManagerDataSource(
            "jdbc:h2:mem:finflow;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000","sa","");
        JdbcTemplate db=new JdbcTemplate(ds);
        db.execute("CREATE TABLE sys_dept(dept_id BIGINT PRIMARY KEY,name VARCHAR(40),enabled INTEGER)");
        db.update("INSERT INTO sys_dept VALUES (2,'产品研发部',1),(7,'市场运营部',1)");
        ResourceDatabasePopulator schema=new ResourceDatabasePopulator(new FileSystemResource("sql/finflow.sql"));
        schema.setSqlScriptEncoding("UTF-8");
        schema.execute(ds);
        app=new FinFlowService(ds);
        LocalDate now=LocalDate.now(ZONE);
        for(LocalDate day:new LocalDate[]{now.minusMonths(1),now}) {
            String month=YearMonth.from(day).toString();
            app.setBudget(finance,params("dept","2","period",month,"amount","30000","revision","0","memo","部门月度经营预算"));
            app.setBudget(finance,params("dept","7","period",month,"amount","12000","revision","0","memo","市场活动预算"));
            add(day,"OFFICE","研发工位显示器采购","5360","4",2);
            add(day,"TRAIN","数据分析与可视化培训","3200","4",2);
            add(day,"HOTEL","上海客户访谈住宿","1680","4",2);
            add(day,"MEAL","产品发布会工作餐","588","7",2);
            add(day,"TRAVEL","杭州出差往返高铁","756.50","2",2);
            if(day.equals(now)){
                add(day,"OFFICE","产品手册印刷","680","1",3);
                add(day,"MEAL","测试团队加班餐","365.60","5",0);
                add(day,"TRAVEL","合肥项目调研交通费","482.50","2",1);
                add(day,"OFFICE","原型测试设备采购","2680","2",0);
                add(day,"HOTEL","苏州供应商走访住宿","1080","2",1);
            }
        }
    }
    void add(LocalDate day,String category,String title,String price,String units,int status) {
        serial++;
        String id=(String)app.submit(serial%2==0?employee:colleague,params("key","example-finflow-"+serial,
                "invoice","DEMO2026"+(1000+serial),"purpose",title,"amount",price,"category",category,"units",units,
                "day",day.withDayOfMonth(Math.max(1,day.getDayOfMonth()-(15-serial))).toString())).get("id");
        if(status!=0) app.decide(boss,params("id",id,"action",status==3?"REJECT":"APPROVE","stage","MANAGER","memo",
            status==3?"请补充印刷数量和单价":"已核对出差或采购事由"));
        if(status==2) app.decide(finance,params("id",id,"action","APPROVE","stage","FINANCE","memo","票据与金额一致，模拟入账"));
    }
    static Map<String,String> params(String... kv) {
        Map<String,String> out=new HashMap<>();
        for(int i=0;i<kv.length;i+=2)out.put(kv[i],kv[i+1]);
        return out;
    }
    static byte[] read(HttpExchange ex) throws IOException {
        ByteArrayOutputStream buf=new ByteArrayOutputStream();
        byte[] data=new byte[2048];
        int size;
        while((size=ex.getRequestBody().read(data))!=-1) {
            if(buf.size()+size>8192) throw new IOException("too large");
            buf.write(data,0,size);
        }
        return buf.toByteArray();
    }
    Object call(HttpExchange ex,String route) throws IOException {
        if(!"local".equals(ex.getRequestHeaders().getFirst("X-FinFlow-Demo")))
            throw new FinFlowService.Rule("仅限本机演示页面");
        String role=ex.getRequestHeaders().getFirst("X-Demo-Role");
        Actor u="employee".equals(role)?employee:"manager".equals(role)?boss:"finance".equals(role)?finance:null;
        if(u==null)throw new FinFlowService.Rule("请选择演示角色");
        String method=ex.getRequestMethod();
        if(method.equals("GET")){
            Map<String,String> p=new HashMap<>();
            String q=ex.getRequestURI().getRawQuery();
            if(q!=null)for(String pair:q.split("&")){
                String[] kv=pair.split("=",2);
                if(kv.length==2)p.put(kv[0],URLDecoder.decode(kv[1],"UTF-8"));
            }
            if("board".equals(route)) return app.board(u,p.get("period"),Long.parseLong(p.getOrDefault("dept","0")));
            if("detail".equals(route))return app.detail(u,p.get("id"));
        }
        if(method.equals("POST")){
            Map<String,String> p=JSON.parseObject(new String(read(ex),StandardCharsets.UTF_8),new com.alibaba.fastjson2.TypeReference<Map<String,String>>(){});
            if("settle".equals(route))return app.settle(u,p);
            if("budget".equals(route))return app.setBudget(u,p);
            if("submit".equals(route))return app.submit(u,p);
            if("decide".equals(route))return app.decide(u,p);
        }
        throw new FinFlowService.Rule("接口不存在");
    }
    void handle(HttpExchange ex) throws IOException {
        int status=200;
        String mime="application/json";
        byte[] data;
        String path=ex.getRequestURI().getPath();
        String origin=ex.getRequestHeaders().getFirst("Origin");
        if(!host.equals(ex.getRequestHeaders().getFirst("Host")) || (origin!=null && !origin.equals("http://"+host))) {
            ex.sendResponseHeaders(403,-1); ex.close(); return;
        }
        try {
            if(path.startsWith("/api/finflow/")) data=JSON.toJSONBytes(call(ex,path.substring("/api/finflow/".length())));
            else if(path.equals("/") || path.matches("/assets/[A-Za-z0-9_-]+\\.(js|css)")){
                data=Files.readAllBytes(Paths.get("demo","dist",path.equals("/")?"index.html":path.substring(1)));
                mime=path.endsWith(".js")?"application/javascript":path.endsWith(".css")?"text/css":"text/html";
            } else {ex.sendResponseHeaders(404,-1);ex.close();return;}
        } catch(FinFlowService.Rule e) {
            status=400; data=JSON.toJSONBytes(params("message",e.getMessage()));
        } catch(Exception e) {
            status=400; data=JSON.toJSONBytes(params("message","请求未完成，请检查数据并刷新"));
            e.printStackTrace();
        }
        ex.getResponseHeaders().set("Content-Type",mime+"; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control","no-store");
        ex.getResponseHeaders().set("Content-Security-Policy","default-src 'self'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'");
        ex.getResponseHeaders().set("X-Content-Type-Options","nosniff");
        ex.sendResponseHeaders(status,data.length);
        try(OutputStream output=ex.getResponseBody()){output.write(data);}
    }
    public static void main(String[] args) throws Exception {
        LocalDemo local=new LocalDemo();
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",18620),16);
        server.createContext("/",local::handle);
        server.setExecutor(Executors.newFixedThreadPool(6));
        server.start();
        System.out.println("FinFlow demo   http://"+host+"/   [Ctrl+C to stop and reset]");
        if(args.length>0 && "--open".equals(args[0]))try{
            if(java.awt.Desktop.isDesktopSupported())java.awt.Desktop.getDesktop().browse(URI.create("http://"+host+"/"));
        } catch(Exception ignored){System.out.println("Open the URL in your browser.");}
    }
}
