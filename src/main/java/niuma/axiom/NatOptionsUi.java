package niuma.axiom;

import java.util.StringJoiner;
import static imgui.moulberry92.ImGui.*;

/** Use font-relative widths and a stable ImGui ID even when a label wraps. */
final class NatOptionsUi {
    private NatOptionsUi(){}

    static String label(String title,float width,float em){
        int columns=Math.max(1,(int)(width/Math.max(1,em))-1);
        if(title.length()<=columns)return title+"###"+title;
        var lines=new StringJoiner("\n");
        for(int i=0;i<title.length();i+=columns)lines.add(title.substring(i,Math.min(i+columns,title.length())));
        return lines+"###"+title;
    }
    static boolean action(String text){
        return button(label(text,getContentRegionAvailX(),getFontSize()),-1,0);
    }
    static boolean header(String text,String shortName){
        com.moulberry.axiom.editor.ImGuiHelper.separatorWithText(getContentRegionAvailX()<text.length()*getFontSize()?shortName:text);
        return true;
    }
    static void help(String message){
        if(room(4))sameLine();
        textDisabled("(?)");
        if(isItemHovered())setTooltip(message);
    }
    static void list(Runnable render){
        float space=Math.min(getFontSize(),getContentRegionAvailX()*.08f);
        indent(space);try{render.run();}finally{unindent(space);}
    }
    static boolean across(int em){return getContentRegionAvailX()>=em*getFontSize();}
    static boolean room(int em){
        return getCursorScreenPosX()+getContentRegionAvailX()-getItemRectMaxX()>=em*getFontSize();
    }
    static void next(int em){if(across(em)&&room(6))sameLine();}
    static int actions(String... labels){
        int width=0;
        for(String name:labels)width=Math.max(width,(name.length()+2)*labels.length);
        boolean row=across(width);
        float w=row?(getContentRegionAvailX()-(labels.length-1)*getStyle().getItemSpacingX())/labels.length:-1;
        int choice=-1;
        for(int i=0;i<labels.length;i++){
            if(row&&i>0)sameLine();
            if(button(label(labels[i],row?w:getContentRegionAvailX(),getFontSize()),w,0))choice=i;
        }
        return choice;
    }
    static boolean option(String text,boolean checked){return toggle(text,checked,false);}
    static boolean choice(String text,boolean checked){return toggle(text,checked,true);}
    private static boolean toggle(String text,boolean checked,boolean radio){
        boolean compact=getContentRegionAvailX()<getFrameHeight()+(text.length()+1)*getFontSize();
        String label=(compact?"":text)+"###"+text;
        boolean result=radio?radioButton(label,checked):checkbox(label,checked);
        if(compact){sameLine();textWrapped(text);}
        return result;
    }
}
