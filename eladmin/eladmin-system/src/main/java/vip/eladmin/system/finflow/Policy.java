package vip.eladmin.system.finflow;

import java.util.*;
import java.math.BigDecimal;
import static vip.eladmin.system.finflow.FinFlowService.*;

/** Versioned examples only. These are internal review reminders, never automatic rejections. */
final class Policy {
    private Policy() {}
    static Map<String,Object> categories() {
        return map("TRAVEL","交通差旅","HOTEL","住宿","MEAL","工作餐","OFFICE","办公采购","TRAIN","培训","OTHER","其他");
    }
    private static String reference(long amount,long units,long cap) {
        long total=cap*units, diff=amount-total;
        return "本单参考总额 "+BigDecimal.valueOf(total,2).toPlainString()+" 元"
                +(diff>0?"，超出 "+BigDecimal.valueOf(diff,2).toPlainString()+" 元。":"，未超出标准。");
    }
    static List<String> evidence(String type,long amount,long units) {
        check(categories().containsKey(type),"费用类型无效");
        List<String> out=new ArrayList<>();
        if("HOTEL".equals(type)) out.add("差旅 01 · 住宿按间夜核对，参考上限 450 元/间夜，超过时请附超标说明。"+reference(amount,units,45000L));
        if("MEAL".equals(type)) out.add("餐费 02 · 工作餐按人次核对，参考上限 100 元/人次，超过时请核对参加人数。"+reference(amount,units,10000L));
        out.add("复核 03 · 单笔满 2,000 元，请核对业务依据、金额与票据。");
        out.add("内控 04 · 申请、初审和复核须由三人分别完成。");
        return out;
    }
    static String review(String type,long amount,long units) {
        evidence(type,amount,units);
        List<String> flags=new ArrayList<>();
        if("HOTEL".equals(type) && amount>45000L*units) flags.add("住宿超参考标准");
        if("MEAL".equals(type) && amount>10000L*units) flags.add("餐费超参考标准");
        if(amount>=200000) flags.add("大额复核");
        return String.join(" · ",flags);
    }
}
