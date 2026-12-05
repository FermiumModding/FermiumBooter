package fermiumbooter.util;

import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Opcodes;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

//Not gross, used by AsmJarScanner
public class ASMClassVisitor extends ClassVisitor {

	// Have you seen these annotations?
	private static final String modDesc = "Lnet/minecraftforge/fml/common/Mod;";
	private static final String configNameDesc = "Lnet/minecraftforge/common/config/Config$Name;";
	private static final String mixinConfigDesc = "Lfermiumbooter/annotations/MixinConfig;";
	private static final String mixinToggleDesc = "Lfermiumbooter/annotations/MixinConfig$MixinToggle;";
	static final String compatHandlingDesc = "Lfermiumbooter/annotations/MixinConfig$CompatHandling;";
	static final String compatHandlingContainerDesc = "Lfermiumbooter/annotations/MixinConfig$CompatHandlingContainer;";
	static final String toggleDesc = "Lfermiumbooter/annotations/MixinConfig$ConfigToggle;";
	static final String toggleContainerDesc = "Lfermiumbooter/annotations/MixinConfig$ConfigToggleContainer;";

	//Highest ASM api the runtime supports
	private static final int ASM_API = findAsmApi();
	
	private static int findAsmApi() {
		for(String api : new String[]{"ASM9", "ASM8", "ASM7", "ASM6"}) {
			try {
				return Opcodes.class.getField(api).getInt(null);
			}
			catch(Exception ignored) { }
		}
		return Opcodes.ASM5;
	}
	
	//Cached visitors
	private ASMAnnotationVisitor modAnnoVisitor = null;
	private ASMAnnotationVisitor mixinConfigAnnoVisitor = null;
	private final List<ASMFieldVisitor> fieldVisitors = new ArrayList<>();

	//Parsed values
	public String className = null;
	public String modid = null;
	public String modName = null;
	public String modVersion = null;
	public String mixinConfigName = null;
	public boolean classloadEarly = false;
	public final List<MixinConfigInfo> mixinToggles = new ArrayList<>();

	public ASMClassVisitor() {
		super(ASM_API);
	}

	@Override
	public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
		this.className = name.replace('/', '.');
	}

	//Class annotation visitation
	@Override
	public AnnotationVisitor visitAnnotation(String desc, boolean visible) {
		//Only bother parsing relevant annotations
		if(modDesc.equals(desc)) {
			this.modAnnoVisitor = new ASMAnnotationVisitor();
			return this.modAnnoVisitor;
		}
		else if(mixinConfigDesc.equals(desc)) {
			this.mixinConfigAnnoVisitor = new ASMAnnotationVisitor();
			return this.mixinConfigAnnoVisitor;
		}
		else return null;
	}

	//Field visitation
	@Override
	public FieldVisitor visitField(int access, String name, String desc, String signature, Object value) {
		//Class annotations are visited before fields, only bother parsing fields if mixinconfig exists
		if(this.mixinConfigAnnoVisitor == null) return null;

		ASMFieldVisitor fieldVisitor = new ASMFieldVisitor(name);
		this.fieldVisitors.add(fieldVisitor);
		return fieldVisitor;
	}

	//End of visitation
	@Override
	public void visitEnd() {
		if(this.modAnnoVisitor != null) {
			this.modid = this.modAnnoVisitor.getString("modid");
			this.modName = this.modAnnoVisitor.getString("name");
			this.modVersion = this.modAnnoVisitor.getString("version");
		}

		if(this.mixinConfigAnnoVisitor != null) {
			this.mixinConfigName = this.mixinConfigAnnoVisitor.getString("name");
			if(this.mixinConfigName == null) return;
			this.classloadEarly = this.mixinConfigAnnoVisitor.getBoolean("classloadEarly", false);

			for(ASMFieldVisitor fieldVisitor : this.fieldVisitors) {
				MixinConfigInfo configInfo = fieldVisitor.toMixinConfigInfo(this.mixinConfigName);
				if(configInfo != null) this.mixinToggles.add(configInfo);
			}
		}
	}

	//Annotation visitor
	public static class ASMAnnotationVisitor extends AnnotationVisitor {

		private final Map<String, Object> values = new HashMap<>();
		//Shared with array visitors so repeated annotations inside a container end up in the same list
		private final List<ASMAnnotationVisitor> nestedVisitors;
		private final String nestedDesc;

		public ASMAnnotationVisitor() {
			this(new ArrayList<>(), compatHandlingDesc);
		}

		/**
		 * Collects nested annotations of type nestedDesc into nestedVisitors, used for repeatable annotation containers
		 */
		public ASMAnnotationVisitor(List<ASMAnnotationVisitor> nestedVisitors, String nestedDesc) {
			super(ASM_API);
			this.nestedVisitors = nestedVisitors;
			this.nestedDesc = nestedDesc;
		}

		public String getString(String key) {
			Object value = this.values.get(key);
			if(!(value instanceof String) || ((String)value).isEmpty()) return null;
			return (String)value;
		}

		public boolean getBoolean(String key, boolean defaultValue) {
			Object value = this.values.get(key);
			return value instanceof Boolean ? (Boolean)value : defaultValue;
		}

		//Annotation value visitation
		@Override
		public void visit(String name, Object value) {
			this.values.put(name, value);
		}

		@Override
		public void visitEnum(String name, String desc, String value) {
			this.values.put(name, value);
		}

		@Override
		public AnnotationVisitor visitAnnotation(String name, String desc) {
			if(this.nestedDesc.equals(desc)) {
				ASMAnnotationVisitor nested = new ASMAnnotationVisitor();
				this.nestedVisitors.add(nested);
				return nested;
			}
			return null;
		}

		@Override
		public AnnotationVisitor visitArray(String name) {
			return new ASMAnnotationVisitor(this.nestedVisitors, this.nestedDesc);
		}

		public MixinConfigInfo.CompatInfo toCompatInfo() {
			String modid = this.getString("modid");
			if(modid == null) return null;
			String reason = this.getString("reason");
			return new MixinConfigInfo.CompatInfo(
					modid,
					this.getString("modName"),
					this.getString("targetVersionRange"),
					this.getBoolean("desired", true),
					this.getBoolean("disableMixin", true),
					this.getBoolean("warnIngame", true),
					reason == null ? "Undefined" : reason);
		}
	}

	//Field visitor
	public static class ASMFieldVisitor extends FieldVisitor {

		private final String fieldName;
		private ASMAnnotationVisitor configNameVisitor = null;
		private ASMAnnotationVisitor mixinToggleVisitor = null;
		private final List<ASMAnnotationVisitor> compatHandlingVisitors = new ArrayList<>();

		public ASMFieldVisitor(String fieldName) {
			super(ASM_API);
			this.fieldName = fieldName;
		}

		//Field annotation visitation
		@Override
		public AnnotationVisitor visitAnnotation(String desc, boolean visible) {
			//Only bother parsing relevant annotations
			if(configNameDesc.equals(desc)) {
				this.configNameVisitor = new ASMAnnotationVisitor();
				return this.configNameVisitor;
			}
			else if(mixinToggleDesc.equals(desc)) {
				this.mixinToggleVisitor = new ASMAnnotationVisitor();
				return this.mixinToggleVisitor;
			}
			else if(compatHandlingDesc.equals(desc)) {
				ASMAnnotationVisitor compatHandlingVisitor = new ASMAnnotationVisitor();
				this.compatHandlingVisitors.add(compatHandlingVisitor);
				return compatHandlingVisitor;
			}
			else if(compatHandlingContainerDesc.equals(desc)) {
				return new ASMAnnotationVisitor(this.compatHandlingVisitors, compatHandlingDesc);
			}
			else return null;
		}

		public MixinConfigInfo toMixinConfigInfo(String mixinConfigName) {
			if(this.mixinToggleVisitor == null) return null;

			//use @Config.Name param for fieldName if present
			String name = this.fieldName;
			if(this.configNameVisitor != null) {
				String configName = this.configNameVisitor.getString("value");
				if(configName != null) name = configName;
			}

			MixinConfigInfo configInfo = new MixinConfigInfo(mixinConfigName, name,
					this.mixinToggleVisitor.getString("mixinJson"),
					this.mixinToggleVisitor.getString("earlyMixin"),
					this.mixinToggleVisitor.getString("lateMixin"),
					this.mixinToggleVisitor.getBoolean("defaultValue", false),
					this.mixinToggleVisitor.getString("condition"),
					this.mixinToggleVisitor.getString("toCompare"));

			for(ASMAnnotationVisitor compatHandlingVisitor : this.compatHandlingVisitors) {
				MixinConfigInfo.CompatInfo compatInfo = compatHandlingVisitor.toCompatInfo();
				if(compatInfo != null) configInfo.compatInfos.add(compatInfo);
			}
			return configInfo;
		}
	}
}
