package com.cinexaft.hypercontrol.base;

import java.io.Closeable;
import java.util.List;

/** Pure-Java DEX query contract in assets/h/dexapi.dex, implemented lazily by FastDexScanner in assets/h/dex~.dex. */
public interface DexScanner extends Closeable {
    final class MethodSpec {
        public final String classDescriptor;
        public final String name;
        public final String descriptor;
        public final int accessFlags;

        public MethodSpec(String classDescriptor, String name, String descriptor, int accessFlags) {
            this.classDescriptor = classDescriptor;
            this.name = name;
            this.descriptor = descriptor;
            this.accessFlags = accessFlags;
        }

        public String className() {
            return descriptorToClassName(classDescriptor);
        }

        public String returnTypeDescriptor() {
            int close = descriptor.indexOf(')');
            return close >= 0 ? descriptor.substring(close + 1) : "";
        }

        public int paramCount() {
            int close = descriptor.indexOf(')');
            if (close <= 1 || descriptor.charAt(0) != '(') return 0;
            int count = 0;
            int pos = 1;
            while (pos < close) {
                char c = descriptor.charAt(pos++);
                while (c == '[' && pos < close) c = descriptor.charAt(pos++);
                if (c == 'L') {
                    int semi = descriptor.indexOf(';', pos);
                    if (semi < 0 || semi > close) return count;
                    pos = semi + 1;
                }
                count++;
            }
            return count;
        }

        public String ref() {
            return classDescriptor + "->" + name + descriptor;
        }

        @Override public boolean equals(Object o) {
            if (this == o) return true;
            if (!(otherInstance(o))) return false;
            MethodSpec m = (MethodSpec) o;
            return classDescriptor.equals(m.classDescriptor)
                    && name.equals(m.name)
                    && descriptor.equals(m.descriptor);
        }

        private boolean otherInstance(Object o) {
            return o instanceof MethodSpec;
        }

        @Override public int hashCode() {
            return (classDescriptor.hashCode() * 31 + name.hashCode()) * 31 + descriptor.hashCode();
        }

        @Override public String toString() {
            return ref();
        }
    }

    final class FieldSpec {
        public final String classDescriptor;
        public final String name;
        public final String typeDescriptor;
        public final int accessFlags;

        public FieldSpec(String classDescriptor, String name, String typeDescriptor, int accessFlags) {
            this.classDescriptor = classDescriptor;
            this.name = name;
            this.typeDescriptor = typeDescriptor;
            this.accessFlags = accessFlags;
        }

        public String className() {
            return descriptorToClassName(classDescriptor);
        }

        @Override public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof FieldSpec f)) return false;
            return classDescriptor.equals(f.classDescriptor) && name.equals(f.name);
        }

        @Override public int hashCode() {
            return classDescriptor.hashCode() * 31 + name.hashCode();
        }
    }

    final class MethodQuery {
        public String packageDescriptorPrefix;
        public String[] exactClassDescriptors;
        public boolean excludeSystemPackages;
        public String name;
        public String returnTypeDescriptor;
        public String protoShorty;
        public int paramCount = -1;
        public String[] exactParamDescriptors;
        public String[] prefixParamDescriptors;
        public int requireModifiers;
        public int forbidModifiers;
        public String[] requireStrings;
        public String[] anyStrings;
        public String[] requireInvokesAny;
        public String[] requireInvokesAny2;

        public MethodQuery packagePrefix(String packageName) {
            this.packageDescriptorPrefix = "L" + packageName.replace('.', '/') + "/";
            return this;
        }

        public MethodQuery exactClasses(String... classDescriptors) {
            this.exactClassDescriptors = classDescriptors;
            return this;
        }

        public MethodQuery excludeSystemPackages() {
            this.excludeSystemPackages = true;
            return this;
        }

        public MethodQuery name(String methodName) {
            this.name = methodName;
            return this;
        }

        public MethodQuery returnType(String descriptor) {
            this.returnTypeDescriptor = descriptor;
            return this;
        }

        public MethodQuery protoShorty(String shorty) {
            this.protoShorty = shorty;
            return this;
        }

        public MethodQuery paramCount(int count) {
            this.paramCount = count;
            return this;
        }

        public MethodQuery paramTypes(String... descriptors) {
            this.exactParamDescriptors = descriptors;
            this.paramCount = descriptors.length;
            return this;
        }

        public MethodQuery paramPrefix(String... descriptors) {
            this.prefixParamDescriptors = descriptors;
            return this;
        }

        public MethodQuery requireModifiers(int mask) {
            this.requireModifiers = mask;
            return this;
        }

        public MethodQuery forbidModifiers(int mask) {
            this.forbidModifiers = mask;
            return this;
        }

        public MethodQuery requireStrings(String... strings) {
            this.requireStrings = strings;
            return this;
        }

        public MethodQuery anyStrings(String... strings) {
            this.anyStrings = strings;
            return this;
        }

        public MethodQuery requireInvokesAny(String... methodRefs) {
            this.requireInvokesAny = methodRefs;
            return this;
        }

        public MethodQuery requireInvokesAny2(String... methodRefs) {
            this.requireInvokesAny2 = methodRefs;
            return this;
        }
    }

    List<MethodSpec> findMethods(MethodQuery query);

    List<String> findClassesUsingString(String literal);

    List<MethodSpec> classMethods(String classDescriptor);

    List<FieldSpec> findUsedFields(MethodSpec method);

    List<MethodSpec> findCallers(MethodSpec target, String optionalRequiredString);

    @Override void close();

    static String descriptorToClassName(String descriptor) {
        if (descriptor != null && descriptor.length() >= 2
                && descriptor.charAt(0) == 'L' && descriptor.charAt(descriptor.length() - 1) == ';') {
            return descriptor.substring(1, descriptor.length() - 1).replace('/', '.');
        }
        return descriptor;
    }

    static String classToDescriptor(Class<?> type) {
        if (type == void.class) return "V";
        if (type == boolean.class) return "Z";
        if (type == byte.class) return "B";
        if (type == char.class) return "C";
        if (type == short.class) return "S";
        if (type == int.class) return "I";
        if (type == long.class) return "J";
        if (type == float.class) return "F";
        if (type == double.class) return "D";
        if (type.isArray()) return "[" + classToDescriptor(type.getComponentType());
        return "L" + type.getName().replace('.', '/') + ";";
    }
}
