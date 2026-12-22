package io.github.denmoth.wro.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.denmoth.wro.Engine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import rearth.oracle.SemanticSearch;

import java.util.ArrayList;

/** Our index and model instead of the English one, which is not even loaded. */
@Mixin(value = SemanticSearch.class, remap = false)
public abstract class SemanticSearchMixin {
    @WrapOperation(method = "<init>", at = @At(value = "INVOKE", target = "Ljava/lang/Thread;start()V"))
    private void wro$noEnglishIndex(Thread thread, Operation<Void> original) {
    }

    @Inject(method = "isReady", at = @At("HEAD"), cancellable = true)
    private void wro$isReady(CallbackInfoReturnable<Boolean> cir) {
        cir.setReturnValue(Engine.isReady());
    }

    @Inject(method = "search", at = @At("HEAD"), cancellable = true)
    private void wro$search(String query, CallbackInfoReturnable<ArrayList<SemanticSearch.SearchResult>> cir) {
        cir.setReturnValue(Engine.search(query));
    }
}
