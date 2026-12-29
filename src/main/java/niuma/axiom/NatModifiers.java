package niuma.axiom;

import java.util.*;
import static niuma.axiom.ParallelApi.*;
import static niuma.axiom.SmoothSettings.require;

/** Current B fragment. Old B/E fragments are decoded only to validate and migrate a preset. */
record NatModifiers(Direction direction,boolean add,boolean remove) {
    static final NatModifiers OFF=new NatModifiers(Direction.BOTH,false,false);
    NatModifiers {
        Objects.requireNonNull(direction);
        require(!(direction==Direction.UP&&remove||direction==Direction.DOWN&&add),"方块修饰符与方向冲突");
    }
    boolean vertical(){return add||remove;}
    Fragment save(){
        return equals(OFF)?Fragment.off(Slot.B):new Fragment(Slot.B,VERSION,
            Map.of("direction",direction.name(),"add",""+add,"remove",""+remove));
    }
    static NatModifiers of(Fragment f){
        var m=f.fields();
        if(m.isEmpty()||m.containsKey("rules"))return OFF;
        require(m.keySet().equals(Set.of("direction","add","remove")),"未知平滑修饰符");
        for(String k:List.of("add","remove"))require(Set.of("true","false").contains(m.get(k)),"修饰符开关无效");
        return new NatModifiers(Direction.valueOf(m.get("direction")),Boolean.parseBoolean(m.get("add")),
            Boolean.parseBoolean(m.get("remove")));
    }
    static boolean migrate(SmoothSettings s){
        var old=s.options;
        if(!old.get(Slot.B).fields().containsKey("rules")&&old.get(Slot.E).fields().isEmpty())return false;
        var rules=NatEngine.plan(new NatFRegistry(s),s,old);
        var dirs=rules.keys().stream().map(Key::direction).distinct().toList();
        var parts=new EnumMap<Slot,Fragment>(Slot.class);
        parts.putAll(old.fragments());
        parts.remove(Slot.E);
        if(old.get(Slot.B).fields().containsKey("rules")){
            parts.remove(Slot.B);
            if(dirs.size()==1&&dirs.getFirst()!=Direction.BOTH)
                parts.put(Slot.B,new NatModifiers(dirs.getFirst(),false,false).save());
        }
        s.options=new Options(parts);
        NatOptions.validate(s);
        return true;
    }
}
