package niuma.axiom;

/** Only resource ceilings may roll a brush back to a smaller complete batch. */
final class NatLimit extends IllegalArgumentException {
    static final long BOX=101L*101*101;
    NatLimit(String reason){super(reason);}
    static void check(boolean ok,String why){if(!ok)throw new NatLimit(why);}
}
