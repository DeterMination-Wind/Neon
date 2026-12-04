package bektools;

import java.io.File;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.TreeSet;

/**
 * Verifies that every concrete class in Neon explicitly overrides all Java 8 {@code default}
 * methods declared on any {@code arc.*} / {@code mindustry.*} host interface it introduces.
 *
 * <p>Why: Mindustry/MindustryX Android APKs desugar host interfaces so {@code default} methods
 * become {@code abstract} at runtime on Android, while Neon's {@code d8 --lib} build does not
 * synthesize forwarding bridges for library interfaces. Any missing override crashes Android ART
 * with {@link AbstractMethodError}.</p>
 */
public final class AndroidHostInterfaceDefaultMethodTest{
    public static void main(String[] args){
        if(args.length == 0){
            throw new IllegalArgumentException("Pass one or more compiled classes directories.");
        }

        Set<String> modClassNames = new TreeSet<>();
        for(String dirPath : args){
            File root = new File(dirPath);
            if(root.isDirectory()){
                collectClassNames(root, "", modClassNames);
            }
        }

        if(modClassNames.isEmpty()){
            throw new AssertionError("No compiled classes found under: " + Arrays.toString(args));
        }

        ClassLoader cl = AndroidHostInterfaceDefaultMethodTest.class.getClassLoader();
        List<String> violations = new ArrayList<>();
        int checkedClasses = 0;

        for(String className : modClassNames){
            Class<?> clazz;
            try{
                clazz = Class.forName(className, false, cl);
            }catch(Throwable ignored){
                // Optional runtime-only classes (e.g. MindustryX-only hooks) cannot be linked in vanilla test classpath.
                continue;
            }

            if(clazz.isInterface() || Modifier.isAbstract(clazz.getModifiers())){
                continue;
            }
            checkedClasses++;

            // Collect interfaces already satisfied by the first host (non-mod) superclass.
            Set<Class<?>> hostSuperInterfaces = new HashSet<>();
            Class<?> cur = clazz.getSuperclass();
            while(cur != null && modClassNames.contains(cur.getName())){
                cur = cur.getSuperclass();
            }
            if(cur != null && isHostClass(cur, modClassNames)){
                collectAllInterfaces(cur, hostSuperInterfaces);
            }

            // Collect interfaces introduced by the concrete class and its mod superclasses.
            Set<Class<?>> modIntroducedInterfaces = new HashSet<>();
            Class<?> scan = clazz;
            while(scan != null && modClassNames.contains(scan.getName())){
                for(Class<?> iface : scan.getInterfaces()){
                    collectInterfaceHierarchy(iface, modIntroducedInterfaces);
                }
                scan = scan.getSuperclass();
            }

            for(Class<?> iface : modIntroducedInterfaces){
                if(!isHostClass(iface, modClassNames)) continue;
                if(hostSuperInterfaces.contains(iface)) continue;

                Method[] ifaceMethods;
                try{
                    ifaceMethods = iface.getMethods();
                }catch(Throwable ignored){
                    continue;
                }

                for(Method m : ifaceMethods){
                    if(!m.isDefault()) continue;
                    try{
                        Method resolved = clazz.getMethod(m.getName(), m.getParameterTypes());
                        if(resolved.getDeclaringClass().isInterface()){
                            violations.add(clazz.getName()
                                + " does not explicitly override default method "
                                + iface.getName() + "#" + m.getName()
                                + "(" + formatParams(m.getParameterTypes()) + ")");
                        }
                    }catch(Throwable ignored){
                    }
                }
            }
        }

        if(!violations.isEmpty()){
            StringBuilder sb = new StringBuilder();
            sb.append("Found ").append(violations.size())
                .append(" Android host-interface default method override violation(s):\n");
            for(String v : violations){
                sb.append("  - ").append(v).append('\n');
            }
            throw new AssertionError(sb.toString());
        }

        System.out.println("AndroidHostInterfaceDefaultMethodTest passed (checked " + checkedClasses + " concrete classes)");
    }

    private static boolean isHostClass(Class<?> type, Set<String> modClassNames){
        String name = type.getName();
        return !modClassNames.contains(name) && (name.startsWith("arc.") || name.startsWith("mindustry."));
    }

    private static void collectAllInterfaces(Class<?> start, Set<Class<?>> out){
        Class<?> cur = start;
        while(cur != null){
            for(Class<?> iface : cur.getInterfaces()){
                collectInterfaceHierarchy(iface, out);
            }
            cur = cur.getSuperclass();
        }
    }

    private static void collectInterfaceHierarchy(Class<?> root, Set<Class<?>> out){
        Queue<Class<?>> queue = new ArrayDeque<>();
        queue.add(root);
        while(!queue.isEmpty()){
            Class<?> iface = queue.poll();
            if(!out.add(iface)) continue;
            for(Class<?> parent : iface.getInterfaces()){
                queue.add(parent);
            }
        }
    }

    private static void collectClassNames(File dir, String pkgPrefix, Set<String> out){
        File[] files = dir.listFiles();
        if(files == null) return;
        for(File f : files){
            String name = f.getName();
            if(f.isDirectory()){
                collectClassNames(f, pkgPrefix.isEmpty() ? name : pkgPrefix + "." + name, out);
            }else if(name.endsWith(".class") && !name.equals("module-info.class") && !name.equals("package-info.class")){
                String simple = name.substring(0, name.length() - 6);
                out.add(pkgPrefix.isEmpty() ? simple : pkgPrefix + "." + simple);
            }
        }
    }

    private static String formatParams(Class<?>[] params){
        StringBuilder sb = new StringBuilder();
        for(int i = 0; i < params.length; i++){
            if(i > 0) sb.append(", ");
            sb.append(params[i].getSimpleName());
        }
        return sb.toString();
    }
}
