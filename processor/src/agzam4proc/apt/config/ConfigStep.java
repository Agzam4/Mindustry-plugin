package agzam4proc.apt.config;

import java.util.Set;

import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;

import com.google.auto.common.MoreElements;
import com.squareup.javapoet.*;

import agzam4proc.AptError;
import agzam4proc.BaseStep;
import agzam4proc.Docs;
import agzam4proc.Proc;
import agzam4proc.apt.config.ConfigAnnotations.Comment;
import agzam4proc.apt.config.ConfigAnnotations.Config;
import agzam4proc.apt.config.ConfigAnnotations.Ignore;
import agzam4proc.apt.config.ConfigAnnotations.Key;
import agzam4proc.apt.config.ConfigAnnotations.NotBlank;
import agzam4proc.apt.config.ConfigAnnotations.NotEmpty;
import agzam4proc.apt.config.ConfigAnnotations.OneOf;
import agzam4proc.apt.config.ConfigAnnotations.Positive;
import agzam4proc.apt.config.ConfigAnnotations.PositiveOrZero;
import agzam4proc.apt.config.ConfigAnnotations.Range;
import agzam4proc.apt.config.ConfigAnnotations.ReadOnly;
import agzam4proc.apt.config.ConfigAnnotations.Section;
import agzam4proc.apt.config.ConfigAnnotations.Secret;
import agzam4proc.apt.config.ConfigAnnotations.Unit;
import agzam4proc.lib.ConfigSerializable;
import agzam4proc.lib.PConfig;
import agzam4proc.lib.PVars;
import agzam4proc.utils.MoreTypeUtils;
import agzam4proc.utils.element.TypeElem;
import agzam4proc.utils.element.VariableElem;
import arc.files.Fi;
import arc.struct.ObjectMap;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Strings;
import arc.util.serialization.Jval;
import arc.util.serialization.Jval.Jformat;

public class ConfigStep extends BaseStep {
	
	private static final String CUSTOM_INIT_METHOD = "init";
	private static final String CUSTOM_PRE_WRITE_METHOD = "preWrite";
	private static final String CONFIG_POST_LOAD_METHOD = "postLoad";
	
	private static final ClassName $Fi = ClassName.get(Fi.class);
	private static final ClassName $PVars = ClassName.get(PVars.class);
	private static final ClassName $Jval = ClassName.get(Jval.class);
	private static final ClassName $Jformat = ClassName.get(Jval.class).nestedClass("Jformat");
	private static final ClassName $Config = ClassName.get(PConfig.class);
	private static final ClassName $StringBuilder = ClassName.get(StringBuilder.class);

	@Override
	public Seq<Class<?>> classes() {
		return Seq.with(Config.class);
	}

	@Override
	public Set<? extends Element> step() {
		var configs = getElements(Config.class);
		var generatedClassNames = new Seq<ClassName>();
		var configTypeElements = new Seq<TypeElement>();

		for (var element : configs) {
			if (!(element instanceof TypeElement typeElement)) continue;

			var config = typeElement.getAnnotation(Config.class);
			if (config == null) continue;
			configTypeElements.add(typeElement);

			TypeElem configType = TypeElem.of(typeElement);
			String filename = config.value();
			ClassName originalClass = ClassName.get(typeElement);

			var fields = new Seq<VariableElem>();
			var fieldDocs = new ObjectMap<String, String>();
			var rangeMap = new ObjectMap<String, RangeInfo>();

			for (var enclosed : typeElement.getEnclosedElements()) {
				if (!enclosed.getKind().isField()) continue;
				if (!enclosed.getModifiers().contains(Modifier.STATIC)) continue;
				if (enclosed.getModifiers().contains(Modifier.TRANSIENT)) continue;

				var varElem = VariableElem.of(MoreElements.asVariable(enclosed));
				if (varElem.hasAnnotation(Ignore.class)) continue;
				fields.add(varElem);

				String doc = null;
				var comment = varElem.getAnnotation(Comment.class);
				if (comment != null) doc = comment.value();
				if (doc == null || doc.isEmpty()) {
					String javadoc = processor.processingEnv().getElementUtils().getDocComment(enclosed);
					if (javadoc != null && !javadoc.isEmpty()) doc = Docs.desc(javadoc).trim();
				}

				RangeInfo range = RangeInfo.of(varElem);
				if (range != null) {
					rangeMap.put(varElem.name, range);
				}

				doc = formatDoc(varElem, doc, range);
				if (doc != null && !doc.isEmpty()) {
					fieldDocs.put(varElem.name, doc);
				}
			}

			// Поиск всех пользовательских классов для автоматической сериализации
			var customClasses = new Seq<TypeElem>();
			var queue = new Seq<TypeElem>();
			boolean anyEnum = false;

			for (var f : fields) {
				if (f.type.isEnum()) anyEnum = true;
				if (f.type.isSeq()) {
					TypeElem generic = f.genericType();
					if (generic != null && generic.isEnum()) anyEnum = true;
					if (isCustomClass(generic) && !customClasses.contains(generic)) {
						customClasses.add(generic);
						queue.add(generic);
					}
				} else if (isCustomClass(f.type) && !customClasses.contains(f.type)) {
					customClasses.add(f.type);
					queue.add(f.type);
				}
			}

			while (!queue.isEmpty()) {
				TypeElem curr = queue.pop();
				for (var f : getSerializableFields(curr)) {
					if (f.type.isEnum()) anyEnum = true;
					if (f.type.isSeq()) {
						TypeElem generic = f.genericType();
						if (generic != null && generic.isEnum()) anyEnum = true;
						if (isCustomClass(generic) && !customClasses.contains(generic)) {
							customClasses.add(generic);
							queue.add(generic);
						}
					} else if (isCustomClass(f.type) && !customClasses.contains(f.type)) {
						customClasses.add(f.type);
						queue.add(f.type);
					}
				}
			}

			String genName = Strings.kebabToCamel("-" + filename + "-config");
			ClassName genClass = ClassName.get(processor.packageName, genName);
			generatedClassNames.add(genClass);

			TypeSpec.Builder classBuilder = TypeSpec.classBuilder(genName)
					.addAnnotation(Proc.generated("agzam4proc.apt.config.ConfigStep"))
					.addModifiers(Modifier.PUBLIC, Modifier.FINAL);

			classBuilder.addField(FieldSpec.builder($Fi, "file", Modifier.STATIC, Modifier.FINAL, Modifier.PUBLIC)
					.initializer(CodeBlock.of("$T.dataDirectory.child($S).child($S)", $PVars, "config", filename + ".hjson")).build());

			if (anyEnum) {
				classBuilder.addMethod(buildParseEnumMethod());
			}

			// Генерация read/write для вложенных POJO классов (без ConfigSerializable)
			for (var customClass : customClasses) {
				if (!customClass.implementsInterface(TypeElem.of(ConfigSerializable.class))) {
					classBuilder.addMethod(buildReadCustomClass(customClass));
					classBuilder.addMethod(buildWriteCustomClass(customClass));
				}
			}

			classBuilder.addMethod(buildLoad(filename, originalClass, configType, fields, rangeMap));
			classBuilder.addMethod(buildSave(filename, originalClass, fields, fieldDocs, rangeMap));

			for (var field : fields) {
				String name = field.name;
				TypeName fieldTypeName = TypeName.get(field.element().asType());
				classBuilder.addField(FieldSpec.builder(fieldTypeName, name, Modifier.STATIC, Modifier.PUBLIC)
						.initializer(CodeBlock.of("$T.$L", originalClass, name)).build());

				var utils = MoreTypeUtils.of(field.type);
				boolean isSecret = field.hasAnnotation(Secret.class);
				boolean isReadOnly = field.hasAnnotation(ReadOnly.class);

				CodeBlock getterCode = isSecret ? CodeBlock.of("() -> $S", "***") : CodeBlock.of("() -> $L", name);
				CodeBlock setterCode;
				if (isReadOnly) {
					setterCode = CodeBlock.of("o -> $T.warn($S, $S)", ClassName.get(Log.class), "Config @ is read-only", filename + "." + name);
				} else if (utils != null) {
					setterCode = CodeBlock.of("o -> $L($L)", name, utils.valueOf.get("o"));
				} else if (field.type.isEnum()) {
					setterCode = CodeBlock.of("o -> $L(parseEnum($T.class, o, $T.$L))", name, field.type.typeName, originalClass, name);
				} else {
					setterCode = CodeBlock.of("o -> $T.warn($S, $S)", ClassName.get(Log.class), "Config @ cannot be modified via command", filename + "." + name);
				}

				if (utils != null || field.type.isEnum()) {
					classBuilder.addField(FieldSpec.builder($Config, name + "Config", Modifier.STATIC, Modifier.PUBLIC)
							.initializer(CodeBlock.of("new $T($S, $S, $T.$L, $L, $L)", 
									$Config, 
									filename + "." + Strings.camelToKebab(name), 
									fieldDocs.get(name, name + " config"),
									originalClass, name,
									getterCode,
									setterCode
									)).build());
				}

				classBuilder.addMethod(buildSetter(filename, originalClass, field, rangeMap.get(name)));
			}

			processor.write(null, classBuilder.build(), typeElement);
		}

		if (!generatedClassNames.isEmpty()) {
			generateConfigsLoader(generatedClassNames, configTypeElements);
		}

		return none();
	}

	private void generateConfigsLoader(Seq<ClassName> generatedClasses, Seq<TypeElement> originatingElements) {
		var classBuilder = TypeSpec.classBuilder("Configs")
				.addAnnotation(Proc.generated("agzam4proc.apt.config.ConfigStep"))
				.addModifiers(Modifier.PUBLIC, Modifier.FINAL);

		var loadMethod = MethodSpec.methodBuilder("load")
				.addModifiers(Modifier.PUBLIC, Modifier.STATIC)
				.returns(void.class);

		for (var genClass : generatedClasses) {
			loadMethod.addStatement("$T.load()", genClass);
		}

		classBuilder.addMethod(loadMethod.build());
		processor.write(null, classBuilder.build(), originatingElements.toArray(Element.class));
	}

	private MethodSpec buildParseEnumMethod() {
		TypeVariableName e = TypeVariableName.get("E", ParameterizedTypeName.get(ClassName.get(Enum.class), TypeVariableName.get("E")));
		return MethodSpec.methodBuilder("parseEnum")
				.addModifiers(Modifier.PRIVATE, Modifier.STATIC)
				.addTypeVariable(e)
				.returns(e)
				.addParameter(ParameterizedTypeName.get(ClassName.get(Class.class), e), "type")
				.addParameter(Object.class, "obj")
				.addParameter(e, "def")
				.addStatement("if (obj == null) return def")
				.addStatement("String str = String.valueOf(obj).trim()")
				.beginControlFlow("try")
				.addStatement("return Enum.valueOf(type, str)")
				.nextControlFlow("catch ($T ignored)", Throwable.class)
				.beginControlFlow("for (E val : type.getEnumConstants())")
				.addStatement("if (val.name().equalsIgnoreCase(str)) return val")
				.endControlFlow()
				.endControlFlow()
				.addStatement("return def")
				.build();
	}

	private MethodSpec buildReadCustomClass(TypeElem type) {
		String methodName = "read" + type.name;
		var method = MethodSpec.methodBuilder(methodName)
				.addModifiers(Modifier.PUBLIC, Modifier.STATIC)
				.returns(type.typeName)
				.addParameter($Jval, "jval");

		method.addStatement("if (jval == null || !jval.isObject()) return null");
		method.addStatement("var obj = new $T()", type.typeName);

		for (var f : getSerializableFields(type)) {
			String fname = f.name;
			String jsonKey = jsonKey(f);
			TypeElem ftype = f.type;
			RangeInfo frange = RangeInfo.of(f);

			if (ftype.isString()) {
				var oneOf = f.getAnnotation(OneOf.class);
				boolean notBlank = f.hasAnnotation(NotBlank.class) || f.hasAnnotation(NotEmpty.class);

				method.beginControlFlow("if (jval.has($S))", jsonKey);
				method.addStatement("var str = jval.get($S).asString()", jsonKey);
				if (notBlank) {
					method.beginControlFlow("if (str != null && !str.isBlank())");
				}
				if (oneOf != null && oneOf.value().length > 0) {
					addOneOfCheck(method, oneOf, "str", "obj." + fname);
				} else {
					method.addStatement("obj.$L = str", fname);
				}
				if (notBlank) {
					method.endControlFlow();
				}
				method.endControlFlow();
			} else if (ftype.isBoolean()) {
				method.beginControlFlow("if (jval.has($S))", jsonKey);
				method.addStatement("obj.$L = jval.get($S).asBool()", fname, jsonKey);
				method.endControlFlow();
			} else if (ftype.isNumber()) {
				method.beginControlFlow("if (jval.has($S))", jsonKey);
				String as = jvalAsMethod(ftype);
				String cast = fieldCast(ftype);
				method.addStatement("var $LVal = $L$L.get($S).$L()", fname, cast, "jval", jsonKey, as);
				if (frange != null) {
					if (frange.hasMin()) {
						method.beginControlFlow("if ($LVal < $L)", fname, formatLit(ftype, frange.min));
						method.addStatement("$LVal = $L", fname, formatLit(ftype, frange.min));
						method.endControlFlow();
					}
					if (frange.hasMax()) {
						method.beginControlFlow("if ($LVal > $L)", fname, formatLit(ftype, frange.max));
						method.addStatement("$LVal = $L", fname, formatLit(ftype, frange.max));
						method.endControlFlow();
					}
				}
				method.addStatement("obj.$L = $LVal", fname, fname);
				method.endControlFlow();
			} else if (ftype.isEnum()) {
				method.beginControlFlow("if (jval.has($S))", jsonKey);
				method.addStatement("obj.$L = parseEnum($T.class, jval.get($S).asString(), obj.$L)", fname, ftype.typeName, jsonKey, fname);
				method.endControlFlow();
			} else if (ftype.isSeq()) {
				TypeElem generic = f.genericType();
				if (generic != null) {
					method.beginControlFlow("if (jval.has($S))", jsonKey);
					method.addStatement("var arr = jval.get($S).asArray()", jsonKey);
					boolean notEmpty = f.hasAnnotation(NotEmpty.class);
					if (notEmpty) {
						method.beginControlFlow("if (!arr.isEmpty())");
					}
					method.addStatement("obj.$L.clear()", fname);
					if (generic.isString()) {
						method.beginControlFlow("for (var elem : arr)");
						method.addStatement("obj.$L.add(elem.isString() ? elem.asString() : elem.toString())", fname);
						method.endControlFlow();
					} else if (generic.isNumber()) {
						String as = jvalAsMethod(generic);
						method.beginControlFlow("for (var elem : arr)");
						method.addStatement("obj.$L.add(elem.$L())", fname, as);
						method.endControlFlow();
					} else if (generic.isBoolean()) {
						method.beginControlFlow("for (var elem : arr)");
						method.addStatement("obj.$L.add(elem.asBool())", fname);
						method.endControlFlow();
					} else if (generic.isEnum()) {
						method.beginControlFlow("for (var elem : arr)");
						method.addStatement("var parsed = parseEnum($T.class, elem.asString(), null)", generic.typeName);
						method.addStatement("if (parsed != null) obj.$L.add(parsed)", fname);
						method.endControlFlow();
					} else if (generic.implementsInterface(TypeElem.of(ConfigSerializable.class))) {
						method.beginControlFlow("for (var elem : arr)");
						method.addStatement("var sub = new $T()", generic.typeName);
						method.addStatement("sub.read(elem)");
						method.addStatement("obj.$L.add(sub)", fname);
						method.endControlFlow();
					} else if (isCustomClass(generic)) {
						method.beginControlFlow("for (var elem : arr)");
						method.addStatement("var sub = read$L(elem)", generic.name);
						method.addStatement("if (sub != null) obj.$L.add(sub)", fname);
						method.endControlFlow();
					}
					if (notEmpty) {
						method.endControlFlow();
					}
					method.endControlFlow();
				}
			} else if (ftype.implementsInterface(TypeElem.of(ConfigSerializable.class))) {
				method.beginControlFlow("if (jval.has($S))", jsonKey);
				method.addStatement("if (obj.$L == null) obj.$L = new $T()", fname, fname, ftype.typeName);
				method.addStatement("obj.$L.read(jval.get($S))", fname, jsonKey);
				method.endControlFlow();
			} else if (isCustomClass(ftype)) {
				method.beginControlFlow("if (jval.has($S))", jsonKey);
				method.addStatement("obj.$L = read$L(jval.get($S))", fname, ftype.name, jsonKey);
				method.endControlFlow();
			}
		}

		boolean hasCompile = type.methods.contains(m -> m.name.equals("compile") && m.parms.isEmpty());
		if (hasCompile) {
			method.addStatement("obj.compile()");
		}
		boolean hasInit = type.methods.contains(m -> m.name.equals(CUSTOM_INIT_METHOD) && m.parms.isEmpty());
		if (hasInit) {
			method.addStatement("obj.$L()", CUSTOM_INIT_METHOD);
		}
		method.addStatement("return obj");
		return method.build();
	}

	private MethodSpec buildWriteCustomClass(TypeElem type) {
		String methodName = "write" + type.name;
		var method = MethodSpec.methodBuilder(methodName)
				.addModifiers(Modifier.PUBLIC, Modifier.STATIC)
				.returns($Jval)
				.addParameter(type.typeName, "obj");

		method.addStatement("if (obj == null) return $T.NULL", $Jval);

		boolean hasPreWrite = type.methods.contains(m -> m.name.equals(CUSTOM_PRE_WRITE_METHOD) && m.parms.isEmpty());
		if(hasPreWrite) {
			method.addStatement("obj.$L()", CUSTOM_PRE_WRITE_METHOD);
		}
		
		method.addStatement("var jval = $T.newObject()", $Jval);

		for (var f : getSerializableFields(type)) {
			String fname = f.name;
			String jsonKey = jsonKey(f);
			TypeElem ftype = f.type;

			if (ftype.isString()) {
				method.addStatement("if (obj.$L != null) jval.put($S, obj.$L)", fname, jsonKey, fname);
			} else if (ftype.isBoolean() || ftype.isNumber()) {
				method.addStatement("jval.put($S, obj.$L)", jsonKey, fname);
			} else if (ftype.isEnum()) {
				method.addStatement("if (obj.$L != null) jval.put($S, obj.$L.name())", fname, jsonKey, fname);
			} else if (ftype.isSeq()) {
				TypeElem generic = f.genericType();
				if (generic != null) {
					method.beginControlFlow("if (obj.$L != null)", fname);
					method.addStatement("var arr = $T.newArray()", $Jval);
					method.beginControlFlow("for ($T item : obj.$L)", generic.typeName, fname);
					if (generic.isString() || generic.isNumber() || generic.isBoolean()) {
						method.addStatement("arr.add($T.valueOf(item))", $Jval);
					} else if (generic.isEnum()) {
						method.addStatement("if (item != null) arr.add(item.name())");
					} else if (generic.implementsInterface(TypeElem.of(ConfigSerializable.class))) {
						method.addStatement("if (item != null) arr.add(item.write())");
					} else if (isCustomClass(generic)) {
						method.addStatement("if (item != null) arr.add(write$L(item))", generic.name);
					}
					method.endControlFlow();
					method.addStatement("jval.put($S, arr)", jsonKey);
					method.endControlFlow();
				}
			} else if (ftype.implementsInterface(TypeElem.of(ConfigSerializable.class))) {
				method.addStatement("if (obj.$L != null) jval.put($S, obj.$L.write())", fname, jsonKey, fname);
			} else if (isCustomClass(ftype)) {
				method.addStatement("if (obj.$L != null) jval.put($S, write$L(obj.$L))", fname, jsonKey, ftype.name, fname);
			}
		}

		method.addStatement("return jval");
		return method.build();
	}

	private MethodSpec buildLoad(String filename, ClassName originalClass, TypeElem configType, Seq<VariableElem> fields, ObjectMap<String, RangeInfo> rangeMap) {
		var method = MethodSpec.methodBuilder("load")
				.addModifiers(Modifier.PUBLIC, Modifier.STATIC)
				.returns(void.class);

		method.beginControlFlow("if (!$L.exists())", "file");
		method.addStatement("$T.warn($S, $L)", ClassName.get(Log.class), "@ config not found, creating default", "file");
		method.addStatement("save()");
		method.addStatement("return");
		method.endControlFlow();

		method.addStatement("var $L = $T.read($L.readString())", "data", $Jval, "file");

		for (var field : fields) {
			String name = field.name;
			String jsonKey = jsonKey(field);
			TypeElem ftype = field.type;
			RangeInfo range = rangeMap.get(name);

			if (ftype.isSeq()) {
				TypeElem generic = field.genericType();
				if (generic != null) {
					method.beginControlFlow("if ($L.has($S))", "data", jsonKey);
					method.addStatement("var arr = $L.get($S).asArray()", "data", jsonKey);
					boolean notEmpty = field.hasAnnotation(NotEmpty.class);
					if (notEmpty) {
						method.beginControlFlow("if (arr.isEmpty())");
						method.addStatement("$T.warn($S, $S)", ClassName.get(Log.class), "Config @ cannot be empty, keeping default", filename + "." + name);
						method.nextControlFlow("else");
					}
					method.addStatement("$L.clear()", name);
					if (generic.isString()) {
						method.beginControlFlow("for (var $L : arr)", "elem");
						method.addStatement("$L.add($L.isString() ? $L.asString() : $L.toString())", name, "elem", "elem", "elem");
						method.endControlFlow();
					} else if (generic.isNumber()) {
						String as = jvalAsMethod(generic);
						method.beginControlFlow("for (var $L : arr)", "elem");
						method.addStatement("$L.add($L.$L())", name, "elem", as);
						method.endControlFlow();
					} else if (generic.isBoolean()) {
						method.beginControlFlow("for (var $L : arr)", "elem");
						method.addStatement("$L.add($L.asBool())", name, "elem");
						method.endControlFlow();
					} else if (generic.isEnum()) {
						method.beginControlFlow("for (var $L : arr)", "elem");
						method.addStatement("var parsed = parseEnum($T.class, $L.asString(), null)", generic.typeName, "elem");
						method.addStatement("if (parsed != null) $L.add(parsed)", name);
						method.endControlFlow();
					} else if (generic.implementsInterface(TypeElem.of(ConfigSerializable.class))) {
						method.beginControlFlow("for (var $L : arr)", "elem");
						method.addStatement("var $L = new $T()", "obj", generic.typeName);
						method.addStatement("$L.read($L)", "obj", "elem");
						method.addStatement("$L.add($L)", name, "obj");
						method.endControlFlow();
					} else if (isCustomClass(generic)) {
						method.beginControlFlow("for (var $L : arr)", "elem");
						method.addStatement("var $L = read$L($L)", "obj", generic.name, "elem");
						method.addStatement("if ($L != null) $L.add($L)", "obj", name, "obj");
						method.endControlFlow();
					}
					if (notEmpty) {
						method.endControlFlow();
					}
					method.endControlFlow();
				}
			} else if (ftype.implementsInterface(TypeElem.of(ConfigSerializable.class))) {
				method.beginControlFlow("if ($L.has($S))", "data", jsonKey);
				method.addStatement("$L.read($L.get($S))", name, "data", jsonKey);
				method.endControlFlow();
			} else if (isCustomClass(ftype)) {
				method.beginControlFlow("if ($L.has($S))", "data", jsonKey);
				method.addStatement("$L = read$L($L.get($S))", name, ftype.name, "data", jsonKey);
				method.endControlFlow();
			} else if (ftype.isEnum()) {
				method.beginControlFlow("if ($L.has($S))", "data", jsonKey);
				method.addStatement("$L = parseEnum($T.class, $L.get($S).asString(), $L)", name, ftype.typeName, "data", jsonKey, name);
				method.endControlFlow();
			} else if (ftype.isString()) {
				var oneOf = field.getAnnotation(OneOf.class);
				boolean notBlank = field.hasAnnotation(NotBlank.class) || field.hasAnnotation(NotEmpty.class);

				method.beginControlFlow("if ($L.has($S))", "data", jsonKey);
				method.addStatement("var str = $L.get($S).asString()", "data", jsonKey);
				if (notBlank) {
					method.beginControlFlow("if (str == null || str.isBlank())");
					method.addStatement("$T.warn($S, $S, $L)", ClassName.get(Log.class), "Config @ cannot be blank, keeping default: @", filename + "." + name, name);
					method.nextControlFlow("else");
				}
				if (oneOf != null && oneOf.value().length > 0) {
					addOneOfCheck(method, oneOf, "str", name);
				} else {
					method.addStatement("$L = str", name);
				}
				if (notBlank) {
					method.endControlFlow();
				}
				method.endControlFlow();
			} else if (ftype.isBoolean()) {
				method.beginControlFlow("if ($L.has($S))", "data", jsonKey);
				method.addStatement("$L = $L.get($S).asBool()", name, "data", jsonKey);
				method.endControlFlow();
			} else if (ftype.isNumber()) {
				String as = jvalAsMethod(ftype);
				String cast = fieldCast(ftype);
				method.beginControlFlow("if ($L.has($S))", "data", jsonKey);
				method.addStatement("var $LVal = $L$L.get($S).$L()", name, cast, "data", jsonKey, as);
				if (range != null) {
					if (range.hasMin()) {
						method.beginControlFlow("if ($LVal < $L)", name, formatLit(ftype, range.min));
						method.addStatement("$T.warn($S, $S, $LVal, $L, $L)", ClassName.get(Log.class),
								"Config @ value @ is less than min @, clamping to @", filename + "." + name, name, formatLit(ftype, range.min), formatLit(ftype, range.min));
						method.addStatement("$LVal = $L", name, formatLit(ftype, range.min));
						method.endControlFlow();
					}
					if (range.hasMax()) {
						method.beginControlFlow("if ($LVal > $L)", name, formatLit(ftype, range.max));
						method.addStatement("$T.warn($S, $S, $LVal, $L, $L)", ClassName.get(Log.class),
								"Config @ value @ is greater than max @, clamping to @", filename + "." + name, name, formatLit(ftype, range.max), formatLit(ftype, range.max));
						method.addStatement("$LVal = $L", name, formatLit(ftype, range.max));
						method.endControlFlow();
					}
				}
				method.addStatement("$L = $LVal", name, name);
				method.endControlFlow();
			}
		}

		boolean hasPostLoad = configType.methods.contains(m -> m.name.equals("postLoad") && m.hasModifiers(Modifier.STATIC) && m.parms.isEmpty());
		if (hasPostLoad) {
			method.addStatement("$T.postLoad()", originalClass);
		}

		return method.build();
	}

	private MethodSpec buildSave(String filename, ClassName originalClass, Seq<VariableElem> fields,
			ObjectMap<String, String> fieldDocs, ObjectMap<String, RangeInfo> rangeMap) {
		var method = MethodSpec.methodBuilder("save")
				.addModifiers(Modifier.PUBLIC, Modifier.STATIC)
				.returns(void.class);

		method.addStatement("$T $L = new $T($S)", $StringBuilder, "sb", $StringBuilder, "{\n");

		for (var field : fields) {
			String name = field.name;
			String jsonKey = jsonKey(field);
			TypeElem ftype = field.type;

			var section = field.getAnnotation(Section.class);
			if (section != null && !section.value().isEmpty()) {
				method.addStatement("$L.append($S)", "sb", "\n\t// --- " + section.value() + " ---------------------------------------- //\n\n");
			}

			String doc = fieldDocs.get(name);
			if (doc != null && !doc.isEmpty()) {
				String escaped = doc.replace("\r", " ").replace("\n", " ");
				method.addStatement("$L.append($S)", "sb", "\t// " + escaped + "\n");
			}

			if (ftype.isSeq()) {
				TypeElem generic = field.genericType();
				if (generic != null) {
					method.addStatement("var $L = $T.newArray()", name + "Arr", $Jval);
					method.beginControlFlow("for ($T $L : $L)", generic.typeName, "item", name);
					if (generic.isString() || generic.isNumber() || generic.isBoolean()) {
						method.addStatement("$L.add($T.valueOf($L))", name + "Arr", $Jval, "item");
					} else if (generic.isEnum()) {
						method.addStatement("if ($L != null) $L.add($L.name())", "item", name + "Arr", "item");
					} else if (generic.implementsInterface(TypeElem.of(ConfigSerializable.class))) {
						method.addStatement("if ($L != null) $L.add($L.write())", "item", name + "Arr", "item");
					} else if (isCustomClass(generic)) {
						method.addStatement("if ($L != null) $L.add(write$L($L))", "item", name + "Arr", generic.name, "item");
					}
					method.endControlFlow();
					method.addStatement("$L.append($S).append($L.toString($T.hjson)).append($S)",
							"sb", "\t" + jsonKey + ": ", name + "Arr", $Jformat, "\n");
				}
			} else if (ftype.implementsInterface(TypeElem.of(ConfigSerializable.class))) {
				method.addStatement("$L.append($S).append($L == null ? $S : $L.write().toString($T.hjson)).append($S)",
						"sb", "\t" + jsonKey + ": ", name, "null", name, $Jformat, "\n");
			} else if (isCustomClass(ftype)) {
				method.addStatement("$L.append($S).append(write$L($L).toString($T.hjson)).append($S)",
						"sb", "\t" + jsonKey + ": ", ftype.name, name, $Jformat, "\n");
			} else if (ftype.isEnum()) {
				method.addStatement("$L.append($S).append($L == null ? $S : $L.name()).append($S)",
						"sb", "\t" + jsonKey + ": ", name, "null", name, "\n");
			} else if (ftype.isString()) {
				method.addStatement("$L.append($S).append($T.valueOf($L).toString($T.plain)).append($S)",
						"sb", "\t" + jsonKey + ": ", $Jval, name, $Jformat, "\n");
			} else {
				method.addStatement("$L.append($S).append($T.valueOf($L).toString($T.hjson)).append($S)",
						"sb", "\t" + jsonKey + ": ", $Jval, name, $Jformat, "\n");
			}
		}

		method.addStatement("$L.append($S)", "sb", "}\n");
		method.addStatement("$L.parent().mkdirs()", "file");
		method.addStatement("$L.writeString($L.toString(), $L)", "file", "sb", false);

		return method.build();
	}

	private MethodSpec buildSetter(String filename, ClassName originalClass, VariableElem field, RangeInfo range) {
		String name = field.name;
		TypeElem ftype = field.type;
		TypeName type = TypeName.get(field.element().asType());

		var method = MethodSpec.methodBuilder(name)
				.addModifiers(Modifier.PUBLIC, Modifier.STATIC)
				.addParameter(type, "value")
				.returns(void.class);

		if (field.hasAnnotation(ReadOnly.class)) {
			method.addStatement("$T.warn($S, $S)", ClassName.get(Log.class), "Config @ is read-only and cannot be changed at runtime", filename + "." + name);
			method.addStatement("return");
			return method.build();
		}

		if (ftype.isString()) {
			boolean notBlank = field.hasAnnotation(NotBlank.class) || field.hasAnnotation(NotEmpty.class);
			if (notBlank) {
				method.beginControlFlow("if (value == null || value.isBlank())");
				method.addStatement("$T.warn($S, $S)", ClassName.get(Log.class), "Config @ cannot be blank, change rejected", filename + "." + name);
				method.addStatement("return");
				method.endControlFlow();
			}

			var oneOf = field.getAnnotation(OneOf.class);
			if (oneOf != null && oneOf.value().length > 0) {
				method.addStatement("var valid = false");
				method.addStatement("var normalized = value");
				for (String opt : oneOf.value()) {
					if (oneOf.ignoreCase()) {
						method.beginControlFlow("if ($S.equalsIgnoreCase(value))", opt);
						method.addStatement("valid = true");
						method.addStatement("normalized = $S", opt);
						method.endControlFlow();
					} else {
						method.beginControlFlow("if ($S.equals(value))", opt);
						method.addStatement("valid = true");
						method.endControlFlow();
					}
				}
				method.beginControlFlow("if (!valid)");
				method.addStatement("$T.warn($S, $S, value)", ClassName.get(Log.class), "Config @ value '@' is not allowed, change rejected", filename + "." + name);
				method.addStatement("return");
				method.endControlFlow();
				method.addStatement("value = normalized");
			}
		}

		if (range != null && ftype.isNumber()) {
			if (range.hasMin()) {
				method.beginControlFlow("if (value < $L)", formatLit(ftype, range.min));
				method.addStatement("value = $L", formatLit(ftype, range.min));
				method.endControlFlow();
			}
			if (range.hasMax()) {
				method.beginControlFlow("if (value > $L)", formatLit(ftype, range.max));
				method.addStatement("value = $L", formatLit(ftype, range.max));
				method.endControlFlow();
			}
		}

		method.addStatement("$L = $L", name, "value");
		method.addStatement("save()");

		return method.build();
	}

	private void addOneOfCheck(MethodSpec.Builder method, OneOf oneOf, String inputVar, String targetField) {
		method.addStatement("var valid = false");
		method.addStatement("var normalized = $L", inputVar);
		for (String opt : oneOf.value()) {
			if (oneOf.ignoreCase()) {
				method.beginControlFlow("if ($S.equalsIgnoreCase($L))", opt, inputVar);
				method.addStatement("valid = true");
				method.addStatement("normalized = $S", opt);
				method.endControlFlow();
			} else {
				method.beginControlFlow("if ($S.equals($L))", opt, inputVar);
				method.addStatement("valid = true");
				method.endControlFlow();
			}
		}
		method.beginControlFlow("if (valid)");
		method.addStatement("$L = normalized", targetField);
		method.endControlFlow();
	}

	private String jvalAsMethod(TypeElem type) {
		if (type.isBoolean()) return "asBool";
		if (type.isByte() || type.isShort() || type.isInt()) return "asInt";
		if (type.isLong()) return "asLong";
		if (type.isFloat()) return "asFloat";
		if (type.isDouble()) return "asDouble";
		if (type.isString()) return "asString";
		throw new AptError(type.element(), "Unsupported field type: @", type);
	}

	private String fieldCast(TypeElem type) {
		if (type.isByte()) return "(byte) ";
		if (type.isShort()) return "(short) ";
		return "";
	}

	private CodeBlock formatLit(TypeElem type, double val) {
		if (type.isLong()) return CodeBlock.of("$LL", (long) val);
		if (type.isFloat()) return CodeBlock.of("$Lf", (float) val);
		if (type.isDouble()) return CodeBlock.of("$L", val);
		if (type.isByte()) return CodeBlock.of("(byte) $L", (int) val);
		if (type.isShort()) return CodeBlock.of("(short) $L", (int) val);
		return CodeBlock.of("$L", (int) val);
	}

	public static boolean isCustomClass(TypeElem type) {
		if (type == null) return false;
		if (type.isPrimitive()) return false;
		if (type.isString()) return false;
		if (type.isNumber()) return false;
		if (type.isBoolean()) return false;
		if (type.isEnum()) return false;
		if (type.isSeq()) return false;
		if (type.isArray()) return false;
		if (type.packageName().startsWith("java.")) return false;
		if (type.packageName().startsWith("arc.")) return false;
		return true;
	}

	public static Seq<VariableElem> getSerializableFields(TypeElem type) {
		var result = new Seq<VariableElem>();
		TypeElem curr = type;
		while (curr != null && isCustomClass(curr)) {
			for (var f : curr.fields) {
				if (f.hasModifiers(Modifier.STATIC)) continue;
				if (f.hasModifiers(Modifier.TRANSIENT)) continue;
				if (!f.hasModifiers(Modifier.PUBLIC)) continue;
				if (f.hasAnnotation(Ignore.class)) continue;
				result.add(f);
			}
			curr = curr.superclass();
		}
		return result;
	}

	private static String jsonKey(VariableElem f) {
		var key = f.getAnnotation(Key.class);
		return (key != null && !key.value().trim().isEmpty()) ? key.value().trim() : f.name;
	}

	private static String formatDoc(VariableElem f, String baseDoc, RangeInfo range) {
		var tags = new Seq<String>();
		var unit = f.getAnnotation(Unit.class);
		if (unit != null && !unit.value().trim().isEmpty()) tags.add("Unit: " + unit.value().trim());
		if (range != null) tags.add("Range: " + range.display);
		var oneOf = f.getAnnotation(OneOf.class);
		if (oneOf != null && oneOf.value().length > 0) tags.add("Allowed: " + String.join(", ", oneOf.value()));
		if (f.hasAnnotation(NotBlank.class)) tags.add("Not Blank");
		if (f.hasAnnotation(NotEmpty.class)) tags.add("Not Empty");
		if (f.hasAnnotation(ReadOnly.class)) tags.add("Read-Only");
		if (f.hasAnnotation(Secret.class)) tags.add("Secret");

		if (tags.isEmpty()) return baseDoc;
		String tagStr = "[" + tags.toString(", ") + "]";
		return (baseDoc == null || baseDoc.isEmpty()) ? tagStr : (baseDoc + " " + tagStr);
	}

	public static class RangeInfo {
		public final double min;
		public final double max;
		public final String display;

		public RangeInfo(double min, double max, String display) {
			this.min = min;
			this.max = max;
			this.display = display;
		}

		public static RangeInfo of(VariableElem f) {
			var range = f.getAnnotation(Range.class);
			if (range != null) {
				double min = -Double.MAX_VALUE;
				double max = Double.MAX_VALUE;
				String val = range.value().trim();
				if (!val.isEmpty()) {
					if (val.contains("..")) {
						int idx = val.indexOf("..");
						String minStr = val.substring(0, idx).trim();
						String maxStr = val.substring(idx + 2).trim();
						if (!minStr.isEmpty()) min = Double.parseDouble(minStr);
						if (!maxStr.isEmpty()) max = Double.parseDouble(maxStr);
					} else {
						min = Double.parseDouble(val);
					}
				} else {
					min = range.min();
					max = range.max();
				}
				String disp = (min > -Double.MAX_VALUE ? formatNum(min) : "") + ".." + (max < Double.MAX_VALUE ? formatNum(max) : "");
				return new RangeInfo(min, max, disp);
			}

			if (f.hasAnnotation(Positive.class)) {
				double min = (f.type.isFloat() || f.type.isDouble()) ? 1e-6 : 1;
				return new RangeInfo(min, Double.MAX_VALUE, "> 0");
			}

			if (f.hasAnnotation(PositiveOrZero.class)) {
				return new RangeInfo(0, Double.MAX_VALUE, ">= 0");
			}

			return null;
		}

		private static String formatNum(double d) {
			if (d == (long) d) return Long.toString((long) d);
			return Double.toString(d);
		}

		public boolean hasMin() { return min > -Double.MAX_VALUE / 2; }
		public boolean hasMax() { return max < Double.MAX_VALUE / 2; }
	}
}
