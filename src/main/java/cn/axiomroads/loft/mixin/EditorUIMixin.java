package cn.axiomroads.loft.mixin;

import com.moulberry.axiom.editor.EditorUI;
import com.moulberry.axiom.tools.ToolManager;
import com.moulberry.axiom.tools.path.PathTool;
import imgui.moulberry92.ImGui;
import imgui.moulberry92.flag.ImGuiKey;
import it.unimi.dsi.fastutil.ints.IntSet;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=EditorUI.class,remap=false)
public abstract class EditorUIMixin {
    // Use Axiom's normal inactive transition to release input and restore it on return.
    // Do not toggle editor mode or the player's game mode merely to show the map.
    @Inject(method="isActiveInternal",at=@At("HEAD"),cancellable=true)
    private static void acl$mapOwnsInput(CallbackInfoReturnable<Boolean> ci) {
        var screen=net.minecraft.client.Minecraft.getInstance().screen;
        if(screen instanceof cn.axiomroads.loft.rail.RailMapScreen ||
           screen instanceof cn.axiomroads.loft.rail.RoadMapScreen)ci.setReturnValue(false);
    }
    // This local is created inside Axiom's canProcessKeybinds gate, after input widgets.
    // It excludes text editing, modal dialogs, special input and the keybind editor.
    @ModifyVariable(method="drawOverlayInternal",at=@At("STORE"),ordinal=0)
    private static IntSet acl$clearPenPath(IntSet usedKeys) {
        var io=ImGui.getIO();
        if(ToolManager.isToolActive()&&ToolManager.getCurrentTool() instanceof PathTool path
            &&io.getKeyAlt()&&!io.getKeyCtrl()&&!io.getKeyShift()&&!io.getKeySuper()
            &&ImGui.isKeyPressed(ImGuiKey.D,false)) {
            path.reset();
            usedKeys.add(GLFW.GLFW_KEY_D);
        }
        return usedKeys;
    }
}
