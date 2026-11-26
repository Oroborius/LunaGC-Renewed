package emu.grasscutter.server.http.handlers;

import static emu.grasscutter.utils.lang.Language.translate;

import com.google.gson.JsonObject;
import emu.grasscutter.Grasscutter;
import emu.grasscutter.database.DatabaseHelper;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.server.http.Router;
import emu.grasscutter.utils.*;
import io.javalin.Javalin;
import io.javalin.http.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import lombok.Getter;

/** Handles all gacha-related HTTP requests. */
public final class GachaHandler implements Router {
    @Getter
    private static final Path gachaMappingsPath = FileUtils.getDataUserPath("gacha/mappings.js");

    @Deprecated(forRemoval = true)
    public static final String gachaMappings = gachaMappingsPath.toString();

    private static void gachaRecords(Context ctx) {
        var sessionKey = ctx.queryParam("s");
        var account = DatabaseHelper.getAccountBySessionKey(sessionKey);
        if (account == null) {
            ctx.status(403).result("Requested account was not found.");
            return;
        }

        int page;
        int gachaType;
        try {
            page = Integer.parseInt(Objects.toString(ctx.queryParam("p"), "0"));
            gachaType = Integer.parseInt(
                    Objects.toString(ctx.queryParam("gachaType"), "0"));
        } catch (NumberFormatException e) {
            ctx.status(400).result("Invalid Wish history query.");
            return;
        }
        if (page < 0 || page > Integer.MAX_VALUE / 10 || gachaType < 0) {
            ctx.status(400).result("Invalid Wish history query.");
            return;
        }

        var data = DispatchUtils.fetchGachaRecords(account.getId(), page, gachaType);
        if (data == null || data.get("retcode").getAsInt() != 0) {
            ctx.status(503).result("Wish history is unavailable.");
            return;
        }
        var records = data.get("records").getAsString();
        var maxPage = data.get("maxPage").getAsLong();

        var locale = account.getLocale();
        var template =
                new String(
                                FileUtils.read(FileUtils.getDataPath("gacha/records.html")), StandardCharsets.UTF_8)
                        .replace("'{{REPLACE_RECORDS}}'", records.replace("<", "\\u003c"))
                        .replace("'{{REPLACE_MAXPAGE}}'", String.valueOf(maxPage))
                        .replace("{{TITLE}}", translate(locale, "gacha.records.title"))
                        .replace("{{DATE}}", translate(locale, "gacha.records.date"))
                        .replace("{{ITEM}}", translate(locale, "gacha.records.item"))
                        .replace("{{LANGUAGE}}", Utils.getLanguageCode(account.getLocale()));
        ctx.contentType(ContentType.TEXT_HTML);
        ctx.result(template);
    }

    private static void gachaDetails(Context ctx) {
        var detailsTemplate = FileUtils.getDataPath("gacha/details.html");
        var sessionKey = ctx.queryParam("s");
        var account = DatabaseHelper.getAccountBySessionKey(sessionKey);
        if (account == null) {
            ctx.status(403).result("Requested account was not found");
            return;
        }

        String template;
        try {
            template = Files.readString(detailsTemplate);
        } catch (IOException e) {
            Grasscutter.getLogger().warn("Failed to read data/gacha/details.html");
            ctx.status(500);
            return;
        }

        // Add translated title etc. to the page.
        var locale = account.getLocale();
        template =
                template
                        .replace("{{TITLE}}", translate(locale, "gacha.details.title"))
                        .replace(
                                "{{AVAILABLE_FIVE_STARS}}", translate(locale, "gacha.details.available_five_stars"))
                        .replace(
                                "{{AVAILABLE_FOUR_STARS}}", translate(locale, "gacha.details.available_four_stars"))
                        .replace(
                                "{{AVAILABLE_THREE_STARS}}",
                                translate(locale, "gacha.details.available_three_stars"))
                        .replace("{{LANGUAGE}}", Utils.getLanguageCode(account.getLocale()));

        // Get the banner info for the banner we want.
        var scheduleIdStr = ctx.queryParam("scheduleId");
        if (scheduleIdStr == null) {
            ctx.status(400).result("Missing scheduleId parameter");
            return;
        }

        int scheduleId;
        try {
            scheduleId = Integer.parseInt(scheduleIdStr);
        } catch (NumberFormatException e) {
            ctx.status(400).result("Invalid scheduleId parameter");
            return;
        }
        var manager = Grasscutter.getGameServer().getGachaSystem();
        var banner = manager.getGachaBanners().get(scheduleId);

        if (banner == null) {
            ctx.status(404).result("This Wish is no longer available.");
            return;
        }

        int fiveStarWeight = Math.min(10000, banner.getWeight(5, 1));
        int fourStarWeight = Math.min(10000 - fiveStarWeight, banner.getWeight(4, 1));
        template = template
                .replace("{{FIVE_STAR_RATE}}", baseRate(fiveStarWeight))
                .replace("{{FOUR_STAR_RATE}}", baseRate(fourStarWeight))
                .replace("{{THREE_STAR_RATE}}", baseRate(10000 - fiveStarWeight - fourStarWeight));

        // Add 5-star items.
        var fiveStarItems = new LinkedHashSet<String>();

        Arrays.stream(banner.getRateUpItems5()).forEach(i -> fiveStarItems.add(Integer.toString(i)));
        Arrays.stream(banner.getFallbackItems5Pool1())
                .forEach(i -> fiveStarItems.add(Integer.toString(i)));
        Arrays.stream(banner.getFallbackItems5Pool2())
                .forEach(i -> fiveStarItems.add(Integer.toString(i)));

        template = template.replace("{{FIVE_STARS}}", "[" + String.join(",", fiveStarItems) + "]");

        // Add 4-star items.
        var fourStarItems = new LinkedHashSet<String>();

        Arrays.stream(banner.getRateUpItems4()).forEach(i -> fourStarItems.add(Integer.toString(i)));
        Arrays.stream(banner.getFallbackItems4Pool1())
                .forEach(i -> fourStarItems.add(Integer.toString(i)));
        Arrays.stream(banner.getFallbackItems4Pool2())
                .forEach(i -> fourStarItems.add(Integer.toString(i)));

        template = template.replace("{{FOUR_STARS}}", "[" + String.join(",", fourStarItems) + "]");

        // Add 3-star items.
        var threeStarItems = new LinkedHashSet<String>();
        Arrays.stream(banner.getFallbackItems3()).forEach(i -> threeStarItems.add(Integer.toString(i)));
        template = template.replace("{{THREE_STARS}}", "[" + String.join(",", threeStarItems) + "]");

        // Done.
        ctx.contentType(ContentType.TEXT_HTML);
        ctx.result(template);
    }

    private static String baseRate(int weight) {
        return String.format(Locale.ROOT, "%.2f%%", weight / 100.0);
    }

    /**
     * Fetches the gacha records for the specified player.
     *
     * @param player The player to fetch the records for.
     * @param response The response to write to.
     * @param page The page to fetch.
     * @param type The gacha type to fetch.
     */
    public static void fetchGachaRecords(Player player, JsonObject response, int page, int type) {
        var playerId = player.getUid();
        var records = DatabaseHelper.getGachaRecords(playerId, page, type).toString();
        var maxPage = DatabaseHelper.getGachaRecordsMaxPage(playerId, page, type);

        // Finish the response.
        response.addProperty("retcode", 0);
        response.addProperty("records", records);
        response.addProperty("maxPage", maxPage);
    }

    @Override
    public void applyRoutes(Javalin javalin) {
        javalin.get("/gacha", GachaHandler::gachaRecords);
        javalin.get("/gacha/details", GachaHandler::gachaDetails);
        javalin.get("/gacha/mappings", ctx -> ctx.contentType("application/javascript").result(FileUtils.read(gachaMappingsPath)));
    }
}
