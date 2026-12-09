/*
 * Copyright 2013-present the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package sh.stubborn.contract.spec;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a field of the contract specification whose value is the path of a file, relative
 * to the contract file, that the contract reads (for example {@code bodyFromFile} or
 * {@code schemaFromFile}). The field's name is the key under which the path appears in a
 * YAML contract.
 * <p>
 * Tools that move contracts away from the directory they were written in, such as a
 * contract broker's publisher, find these keys by reflection so that the referenced files
 * travel with the contracts. Annotate every new field that holds such a path. A file key
 * declared on contract metadata is only found when its metadata class is on the tool's
 * classpath, so keep such metadata in {@code stubborn-contract-verifier}.
 *
 * @author Tim Ysewyn
 * @since 0.2.5
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface FileKey {

}
