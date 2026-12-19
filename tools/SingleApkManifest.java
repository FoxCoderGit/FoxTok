import java.nio.file.*;
import pxb.android.axml.*;

/** Edits only the outer manifest. The pinned nested original APK is never rewritten. */
public final class SingleApkManifest {
    static final String ANDROID="http://schemas.android.com/apk/res/android";
    static void string(NodeVisitor n,String name,int id,String value){n.attr(ANDROID,name,id,3,value);}
    static void bool(NodeVisitor n,String name,int id,boolean value){n.attr(ANDROID,name,id,0x12,value?-1:0);}
    static void component(NodeVisitor application,String kind,String name) {
        NodeVisitor n=application.child(null,kind);
        string(n,"name",0x01010003,name);
        string(n,"process",0x01010011,":foxtok");
        if(kind.equals("activity")) {
            string(n,"label",0x01010001,"FoxTok");
            string(n,"taskAffinity",0x01010012,"com.zhiliaoapp.musically.foxtok");
            n.attr(ANDROID,"launchMode",0x0101001d,0x10,2);
            bool(n,"hardwareAccelerated",0x010102d3,true);
            bool(n,"exported",0x01010010,true);
            NodeVisitor f=n.child(null,"intent-filter");
            NodeVisitor a=f.child(null,"action");string(a,"name",0x01010003,"android.intent.action.MAIN");a.end();
            NodeVisitor c=f.child(null,"category");string(c,"name",0x01010003,"android.intent.category.LAUNCHER");c.end();f.end();
        } else if(kind.equals("provider")) {
            string(n,"authorities",0x01010018,"com.zhiliaoapp.musically.foxtok.settings");
            bool(n,"exported",0x01010010,false);
        } else {
            string(n,"permission",0x01010006,"android.permission.BIND_JOB_SERVICE");
            bool(n,"exported",0x01010010,true);
        }
        n.end();
    }
    public static void main(String[] args) throws Exception {
        AxmlWriter writer=new AxmlWriter();
        new AxmlReader(Files.readAllBytes(Path.of(args[0]))).accept(new AxmlVisitor(writer) {
            @Override public NodeVisitor child(String ns,String name){return wrap(super.child(ns,name),name);}
            NodeVisitor wrap(NodeVisitor delegate,String name) {
                return new NodeVisitor(delegate) {
                    @Override public void attr(String ns,String key,int id,int type,Object value) {
                        if(name.equals("uses-sdk") && key.equals("minSdkVersion")) super.attr(ns,key,id,0x10,28);
                        else if(name.equals("application") && key.equals("allowBackup")) super.attr(ns,key,id,0x12,0);
                        else if(name.equals("application") && key.equals("fullBackupContent")) super.attr(ns,key,id,0x12,0);
                        else if(name.equals("application") && key.equals("appComponentFactory")) super.attr(ns,key,id,3,"dev.foxtok.loader.SafeComponentFactory");
                        else super.attr(ns,key,id,type,value);
                    }
                    @Override public NodeVisitor child(String ns,String childName){
                        if(childName.equals("category")) return new NodeVisitor() {
                            NodeVisitor category;
                            @Override public void attr(String attrNs,String key,int id,int type,Object value) {
                                if("android.intent.category.LAUNCHER".equals(value)) return;
                                if(category==null) category=delegate.child(ns,childName);
                                category.attr(attrNs,key,id,type,value);
                            }
                            @Override public void end(){if(category!=null)category.end();}
                        };
                        return wrap(super.child(ns,childName),childName);
                    }
                    @Override public void end(){
                        if(name.equals("application")) {
                            component(delegate,"activity","dev.foxtok.app.MainActivity");
                            component(delegate,"provider","dev.foxtok.app.SettingsProvider");
                            component(delegate,"service","dev.foxtok.app.UpdateJob");
                        }
                        super.end();
                    }
                };
            }
        });
        Files.write(Path.of(args[1]),writer.toByteArray());
    }
}
