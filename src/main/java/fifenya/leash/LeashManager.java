private static void onTap(TapEvent event) {
    if (Vars.headless) return;
    
    Unit foundUnit = null;
    Player foundPlayer = null;
    float bestDist = TAP_RADIUS;
    
    // Получаем мировые координаты из тайла
    float worldX = event.tile.worldx();
    float worldY = event.tile.worldy();

    for (Unit u : Groups.unit) {
        if (u.dead() || !u.isAdded()) continue;
        float d = Mathf.dst(u.x, u.y, worldX, worldY);
        if (d < bestDist) {
            bestDist = d;
            foundUnit = u;
        }
    }

    for (Player p : Groups.player) {
        Unit u = p.unit();
        if (u == null || u.dead() || !u.isAdded()) continue;
        float d = Mathf.dst(u.x, u.y, worldX, worldY);
        if (d < bestDist) {
            bestDist = d;
            foundPlayer = p;
            foundUnit = u;
        }
    }

    if (foundUnit != null) {
        Vec2 screen = Core.camera.project(worldX, worldY);
        LeashUI.showMenu(foundUnit, foundPlayer, screen.x, screen.y);
    } else {
        LeashUI.hideMenu();
    }
}