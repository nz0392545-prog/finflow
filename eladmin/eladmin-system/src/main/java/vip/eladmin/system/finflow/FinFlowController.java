package vip.eladmin.system.finflow;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import vip.eladmin.common.exception.BadRequestException;
import vip.eladmin.common.websocket.MsgType;
import vip.eladmin.common.websocket.SocketMsg;
import vip.eladmin.common.websocket.WebSocketServer;
import vip.eladmin.system.model.entity.User;
import vip.eladmin.system.service.AuthorizationService;
import javax.sql.DataSource;
import java.util.*;
import java.util.function.Supplier;
import static vip.eladmin.system.finflow.FinFlowService.*;

/** Spring/ELADMIN boundary. No demo accounts, role overrides or client-supplied principals. */
@RestController
@RequestMapping("/api/finflow")
@PreAuthorize("@el.check('finflow:view')")
public class FinFlowController {
    private static final Logger LOG = LoggerFactory.getLogger(FinFlowController.class);
    private final FinFlowService service;
    private final AuthorizationService auth;

    public FinFlowController(DataSource source,AuthorizationService auth) {
        this.service=new FinFlowService(source);
        this.auth=auth;
    }

    private Actor current() {
        User u=auth.getCurrentOperator();
        check(Boolean.TRUE.equals(u.getEnabled()) && auth.hasPermission(u,"finflow:view"),"无访问权限");
        long dept=u.getDept()==null?0:u.getDept().getId();
        return new Actor(u.getId(),u.getNickName(),dept,auth.hasPermission(u,"finflow:submit"),
            auth.resolveScope(u,"finflow:manage")::allowsDept,
            auth.resolveScope(u,"finflow:audit")::allowsDept,
            auth.resolveScope(u,"finflow:budget")::allowsDept);
    }

    private Map<String,Object> run(Supplier<Map<String,Object>> handler) {
        try { return handler.get(); }
        catch (Rule e) { throw new BadRequestException(e.getMessage()); }
    }

    @GetMapping("/board")
    public Map<String,Object> board(@RequestParam(value="period",required=false) String period,
                                     @RequestParam(value="dept",defaultValue="0") long dept) {
        return run(() -> service.board(current(),period,dept));
    }

    @GetMapping("/detail")
    public Map<String,Object> detail(@RequestParam("id") String id) {
        return run(() -> service.detail(current(),id));
    }

    @PostMapping("/budget")
    public Map<String,Object> budget(@RequestBody Map<String,String> data) {
        return run(() -> service.setBudget(current(),data));
    }

    @PostMapping("/settle")
    public Map<String,Object> settle(@RequestBody Map<String,String> data) {
        return run(() -> service.settle(current(),data));
    }

    @PostMapping("/submit")
    public Map<String,Object> submit(@RequestBody Map<String,String> data) {
        return run(() -> service.submit(current(),data));
    }

    @PostMapping("/decide")
    public Map<String,Object> decide(@RequestBody Map<String,String> data) {
        Map<String,Object> result=run(() -> service.decide(current(),data));
        // The service transaction has committed. The timeline remains authoritative offline.
        Long owner=((Number)result.remove("owner")).longValue();
        if(!"WITHDRAWN".equals(result.get("stage"))) {
            try {
                WebSocketServer.sendToUserIds(new SocketMsg("费用报销进度已更新",MsgType.FINFLOW,result),
                        Collections.singletonList(owner));
            } catch (RuntimeException ex) {
                LOG.warn("FinFlow live notification unavailable for {}",result.get("id"));
            }
        }
        return result;
    }
}
