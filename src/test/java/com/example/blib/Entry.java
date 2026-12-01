package com.example.blib;

import net.fabricmc.api.ModInitializer;

/** 跨制品依赖用例里的被依赖方入口点：同 {@code adep}，只需要它在制品里存在。 */
public class Entry implements ModInitializer {
    @Override
    public void onInitialize() {}
}
