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

package sh.stubborn.contract.verifier.inprogress.spock;

import org.opentest4j.TestAbortedException;
import org.spockframework.runtime.extension.IAnnotationDrivenExtension;
import org.spockframework.runtime.extension.IMethodInterceptor;
import org.spockframework.runtime.model.FeatureInfo;
import org.spockframework.runtime.model.MethodInfo;
import org.spockframework.runtime.model.SpecInfo;
import sh.stubborn.contract.verifier.inprogress.InProgressContracts;

/**
 * Rethrows any failure of a feature marked {@link InProgress} as a
 * {@link TestAbortedException}, with the original failure as its cause. Covers the
 * feature itself and the {@code setup()} and {@code cleanup()} methods it runs, which are
 * typically declared by the base class of the generated specification. A failed condition
 * is caught too: Spock throws it from the feature method, after evaluating the conditions
 * before it. Each iteration of a data-driven feature is aborted on its own.
 *
 * @author Jakub Havlik
 * @since 0.2.6
 */
public class InProgressExtension implements IAnnotationDrivenExtension<InProgress> {

	@Override
	public void visitFeatureAnnotation(InProgress annotation, FeatureInfo feature) {
		String featureName = feature.getName();
		IMethodInterceptor aborting = (invocation) -> {
			try {
				invocation.proceed();
			}
			catch (Throwable throwable) {
				throw new TestAbortedException(InProgressContracts.notMetYet(featureName), throwable);
			}
		};
		feature.getFeatureMethod().addInterceptor(aborting);
		IMethodInterceptor abortingForThisFeature = (invocation) -> {
			if (invocation.getFeature() == feature) {
				aborting.intercept(invocation);
			}
			else {
				invocation.proceed();
			}
		};
		for (SpecInfo spec : feature.getSpec().getSpecsBottomToTop()) {
			for (MethodInfo fixture : spec.getSetupMethods()) {
				fixture.addInterceptor(abortingForThisFeature);
			}
			for (MethodInfo fixture : spec.getCleanupMethods()) {
				fixture.addInterceptor(abortingForThisFeature);
			}
		}
	}

}
