package cn.axiomroads.loft.mixin;

import cn.axiomroads.loft.rail.RailMapAccess;
import com.moulberry.axiom.editor.windows.MainMenuBar;
import com.moulberry.axiom.tools.ToolManager;
import com.moulberry.axiom.tools.path.PathTool;
import imgui.moulberry92.ImGui;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=MainMenuBar.class,remap=false)
public abstract class RailMapMenuMixin {
    @Inject(method="render",at=@At(value="INVOKE",target="Limgui/moulberry92/ImGui;endMainMenuBar()V"))
    private static void acl$mapButton(CallbackInfo ci) {
        if(ImGui.button("二维地图")) {
            ToolManager.setTool(PathTool.class);ToolManager.setToolSelected(true);
            ((RailMapAccess)ToolManager.getCurrentTool()).acl$openMap();
        }
        if(ImGui.button("公路路网")) {
            ToolManager.setTool(PathTool.class);
            ToolManager.setToolSelected(true);
            ((RailMapAccess)ToolManager.getCurrentTool()).acl$openRoads();
        }
    }
}
