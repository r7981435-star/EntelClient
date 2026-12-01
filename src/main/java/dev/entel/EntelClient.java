package dev.entel;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import org.lwjgl.glfw.GLFW;
import java.util.*;
import java.nio.file.*;
public class EntelClient implements ClientModInitializer {
 static final Map<String,Boolean> modules=new LinkedHashMap<>();
 static KeyMapping guiKey;
 static boolean held=false;
 static int ticks=0;
 static final Path config=Path.of("config","entel.properties");
 static final Set<String> reported=new HashSet<>();
 public void onInitializeClient(){
 guiKey=KeyBindingHelper.registerKeyBinding(new KeyMapping("key.entelclient.gui",GLFW.GLFW_KEY_RIGHT_SHIFT,KeyMapping.Category.register(Identifier.fromNamespaceAndPath("entelclient","controls"))));
 for(String s:List.of("Sprint","AutoRespawn","BaseFinder","Fullbright","AutoJump","SafeWalk","AutoAttack","AutoUse","Coordinates","AntiAFK","AutoSneak","NoJumpDelay","AutoSwim","SpeedHUD","DirectionHUD","HealthHUD","AutoTotem","Scaffold")) modules.put(s,false);
 try { Properties p=new Properties(); if(Files.exists(config)){try(var in=Files.newInputStream(config)){p.load(in);} modules.replaceAll((n,v)->Boolean.parseBoolean(p.getProperty(n,"false")));}}catch(Exception ignored){}
 ClientTickEvents.END_CLIENT_TICK.register(c->{
 while(guiKey.consumeClick())if(c.screen==null)c.setScreen(new Menu());
 if(c.player==null||c.level==null)return;
 if(modules.get("Sprint")&&c.options.keyUp.isDown()&&!c.player.isShiftKeyDown())c.player.setSprinting(true);
 if(modules.get("AutoRespawn")&&c.player.isDeadOrDying())c.player.respawn();
 if(modules.get("Fullbright"))c.player.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.NIGHT_VISION,300,0,false,false,false));
 if(c.screen==null){
 if(modules.get("Scaffold")) scaffold(c);
 if(modules.get("AutoJump")&&c.player.onGround()&&c.options.keyUp.isDown())c.player.jumpFromGround();
 if(modules.get("SafeWalk")&&c.player.onGround()&&c.level.isEmptyBlock(BlockPos.containing(c.player.getX()+c.player.getDeltaMovement().x*2,c.player.getY()-0.5,c.player.getZ()+c.player.getDeltaMovement().z*2)))c.player.setShiftKeyDown(true);
 if(modules.get("AutoAttack")&&c.crosshairPickEntity!=null&&c.player.getAttackStrengthScale(0)>=1&&c.gameMode!=null){c.gameMode.attack(c.player,c.crosshairPickEntity);c.player.swing(net.minecraft.world.InteractionHand.MAIN_HAND);}
 if(modules.get("AutoUse")&&c.gameMode!=null&&c.player.getMainHandItem().getItem() instanceof net.minecraft.world.item.BlockItem&&c.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit&&c.player.tickCount%4==0)c.gameMode.useItemOn(c.player,net.minecraft.world.InteractionHand.MAIN_HAND,hit);
 if(modules.get("AntiAFK")&&c.player.tickCount%600==0&&c.player.onGround())c.player.jumpFromGround();
 }
 if(modules.get("AutoSneak"))c.player.setShiftKeyDown(true);
 if(modules.get("AutoSwim")&&c.player.isInWater())c.player.setSprinting(true);
 if(modules.get("NoJumpDelay")&&c.player.onGround()&&c.options.keyJump.isDown())c.player.jumpFromGround();
 if(modules.get("AutoTotem")&&c.gameMode!=null&&c.player.getOffhandItem().isEmpty()){
 for(int i=0;i<36;i++)if(c.player.getInventory().getItem(i).is(net.minecraft.world.item.Items.TOTEM_OF_UNDYING)){
 c.gameMode.handleInventoryMouseClick(c.player.inventoryMenu.containerId,i<9?36+i:i,40,net.minecraft.world.inventory.ClickType.SWAP,c.player);break;}
 }
 StringBuilder hud=new StringBuilder();
 if(modules.get("Coordinates"))hud.append(c.player.blockPosition().toShortString());
 if(modules.get("SpeedHUD"))hud.append(String.format(java.util.Locale.ROOT," | %.1f b/s",c.player.getDeltaMovement().horizontalDistance()*20));
 if(modules.get("DirectionHUD"))hud.append(" | ").append(c.player.getDirection().getName());
 if(modules.get("HealthHUD"))hud.append(" | HP ").append((int)c.player.getHealth());
 if(!hud.isEmpty())c.player.displayClientMessage(Component.literal(hud.toString()),true);
 if(modules.get("BaseFinder")&&++ticks%1==0){
 BlockPos center=c.player.blockPosition();
 int cx=(center.getX()>>4)<<4, cz=(center.getZ()>>4)<<4;
 int y=c.level.getMinY()+Math.floorMod(ticks,Math.max(1,c.level.getHeight()));
 BlockPos.MutableBlockPos pos=new BlockPos.MutableBlockPos();
 for(int x=cx;x<cx+16;x++)for(int z=cz;z<cz+16;z++){
 pos.set(x,y,z); var b=c.level.getBlockState(pos).getBlock();
 if(b==Blocks.CHEST||b==Blocks.BARREL||b==Blocks.CRAFTING_TABLE||b==Blocks.FURNACE||b==Blocks.GLASS||b==Blocks.ENDER_CHEST){
 String loc=x+" "+y+" "+z;
 if(reported.add(loc))c.player.displayClientMessage(Component.literal("[Entel] Suspicious block: "+loc),false);
 }
 }
 }
 });
 }
 static void scaffold(Minecraft c){
 if(c.gameMode==null||c.player==null||c.level==null)return;
 if(!c.options.keyUp.isDown()&&!c.options.keyDown.isDown()&&!c.options.keyLeft.isDown()&&!c.options.keyRight.isDown())return;
 BlockPos target=BlockPos.containing(c.player.getX(),c.player.getY()-0.5,c.player.getZ());
 if(!c.level.getBlockState(target).canBeReplaced())return;
 var hand=net.minecraft.world.InteractionHand.MAIN_HAND;
 int old=c.player.getInventory().getSelectedSlot(), slot=-1;
 if(c.player.getOffhandItem().getItem() instanceof net.minecraft.world.item.BlockItem)hand=net.minecraft.world.InteractionHand.OFF_HAND;
 else {for(int i=0;i<9;i++)if(c.player.getInventory().getItem(i).getItem() instanceof net.minecraft.world.item.BlockItem){slot=i;break;}if(slot<0)return;}
 for(var dir:net.minecraft.core.Direction.values()){
 BlockPos support=target.relative(dir);
 if(c.level.getBlockState(support).canBeReplaced())continue;
 var face=dir.getOpposite();
 var hit=net.minecraft.world.phys.Vec3.atCenterOf(support).add(face.getStepX()*0.5,face.getStepY()*0.5,face.getStepZ()*0.5);
 if(slot>=0)c.player.getInventory().setSelectedSlot(slot);
 try{var result=c.gameMode.useItemOn(c.player,hand,new net.minecraft.world.phys.BlockHitResult(hit,face,support,false));if(result.consumesAction())c.player.swing(hand);}finally{if(slot>=0)c.player.getInventory().setSelectedSlot(old);}
 break;
 }
 }
 static void save(){try{Files.createDirectories(config.getParent());Properties p=new Properties();modules.forEach((n,v)->p.setProperty(n,v.toString()));try(var out=Files.newOutputStream(config)){p.store(out,"Entel Client");}}catch(Exception ignored){}}
 static class Menu extends Screen{
 final String[][] groups={{"Combat","AutoAttack","AutoTotem"},{"Movement","Sprint","AutoJump","SafeWalk","AutoSneak","NoJumpDelay","AutoSwim"},{"Render","Fullbright","Coordinates","SpeedHUD","DirectionHUD","HealthHUD"},{"Player","AutoRespawn","AutoUse","AntiAFK"},{"World","BaseFinder","Scaffold"}};
 int category=0;
 boolean mouseHeld=false;
 static long vg=0;
 static boolean failed=false;
 final Map<String,Float> animation=new HashMap<>();
 Menu(){super(Component.literal("Entel Client"));}
 static void rounded(long vg,float x,float y,float w,float h,float radius,int argb){
 try(var color=org.lwjgl.nanovg.NVGColor.calloc()){
 org.lwjgl.nanovg.NanoVG.nvgRGBA((byte)(argb>>16),(byte)(argb>>8),(byte)argb,(byte)(argb>>>24),color);
 org.lwjgl.nanovg.NanoVG.nvgBeginPath(vg);
 org.lwjgl.nanovg.NanoVG.nvgRoundedRect(vg,x,y,w,h,radius);
 org.lwjgl.nanovg.NanoVG.nvgFillColor(vg,color);
 org.lwjgl.nanovg.NanoVG.nvgFill(vg);
 }}
 public void render(GuiGraphics g,int mx,int my,float delta){
 int w=Math.min(500,width-16),h=Math.min(245,height-12),x=(width-w)/2,y=(height-h)/2;
 int side=Math.min(110,w/3),right=x+side+12,rw=w-side-24;
 int rh=Math.max(15,Math.min(27,(h-64)/6));
 boolean down=GLFW.glfwGetMouseButton(Minecraft.getInstance().getWindow().handle(),GLFW.GLFW_MOUSE_BUTTON_LEFT)==GLFW.GLFW_PRESS;
 boolean click=down&&!mouseHeld;mouseHeld=down;
 for(int i=0;i<groups.length;i++)if(click&&mx>=x+8&&mx<x+side&&my>=y+45+i*27&&my<y+69+i*27)category=i;
 for(int j=1;j<groups[category].length;j++){int yy=y+47+(j-1)*(rh+2);String n=groups[category][j];if(click&&mx>=right&&mx<right+rw&&my>=yy&&my<yy+rh){modules.put(n,!modules.get(n));save();}}
 if(!failed)try{
 if(vg==0)vg=org.lwjgl.nanovg.NanoVGGL3.nvgCreate(org.lwjgl.nanovg.NanoVGGL3.NVG_ANTIALIAS|org.lwjgl.nanovg.NanoVGGL3.NVG_STENCIL_STROKES);
 if(vg==0)throw new IllegalStateException("NanoVG context");
 float ratio=(float)Minecraft.getInstance().getWindow().getWidth()/width;
 org.lwjgl.nanovg.NanoVG.nvgBeginFrame(vg,width,height,ratio);
 rounded(vg,0,0,width,height,0,0xAA080811);
 rounded(vg,x,y,w,h,12,0xFF14141F);
 rounded(vg,x+4,y+4,side,h-8,10,0xFF202031);
 rounded(vg,right,y+12,rw,24,7,0xFF38265B);
 for(int i=0;i<groups.length;i++)rounded(vg,x+8,y+45+i*27,side-8,24,6,i==category?0xFF7046B8:0xFF29293A);
 for(int j=1;j<groups[category].length;j++){String n=groups[category][j];int yy=y+47+(j-1)*(rh+2);boolean on=modules.get(n);float a=animation.getOrDefault(n,on?1f:0f);a+=( (on?1f:0f)-a)*0.18f;animation.put(n,a);
 rounded(vg,right,yy,rw,rh,6,mx>=right&&mx<right+rw&&my>=yy&&my<yy+rh?0xFF343449:0xFF242434);
 rounded(vg,right+rw-34,yy+rh/2f-6,26,12,6,on?0xFF9868EF:0xFF4B4B5C);
 rounded(vg,right+rw-32+a*14,yy+rh/2f-4,8,8,4,0xFFF4EFFF);
 }
 org.lwjgl.nanovg.NanoVG.nvgEndFrame(vg);
 }catch(Throwable e){failed=true;System.err.println("[Entel] NanoVG unavailable: "+e);}
 if(failed){g.fill(x,y,x+w,y+h,0xFF14141F);for(int i=0;i<groups.length;i++)g.fill(x+8,y+45+i*27,x+side,y+69+i*27,i==category?0xFF7046B8:0xFF29293A);}
 g.drawCenteredString(font,"ENTEL CLIENT",x+w/2,y+20,0xFFE0CCFF);
 for(int i=0;i<groups.length;i++)g.drawString(font,groups[i][0],x+15,y+53+i*27,0xFFFFFFFF);
 for(int j=1;j<groups[category].length;j++){String n=groups[category][j];int yy=y+47+(j-1)*(rh+2);g.drawString(font,n,right+8,yy+Math.max(2,(rh-8)/2),modules.get(n)?0xFFC4A5FF:0xFFE0E0E8);if(failed)g.drawString(font,modules.get(n)?"ON":"OFF",right+rw-28,yy+3,0xFFFFFFFF);}
 }
 public boolean isPauseScreen(){return false;}
 }
}
