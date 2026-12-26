import { Text } from "@mantine/core";
import { IconBolt, IconLayoutGrid, IconPhoto, IconUser } from "@tabler/icons-react";
import { useEffect, useState } from "react";
import type { TemplatePublic } from "../api/types";
import { categoryOf, tileColumns, trendingOf } from "../lib/phonePreview";
import classes from "./PhonePreview.module.css";

const TRENDING_MS = 4000;

/** A cover the way the app shows it: the moving one when the template has it. */
function Cover({ appId, t }: { appId: string; t: TemplatePublic }) {
  // The catalog's own URLs are /v1/app/... (they need an app key); the console uses the member routes.
  const kind = t.cover_gif_url ? "cover-gif" : t.cover_url ? "cover" : null;
  return kind && <img src={`/v1/apps/${appId}/templates/${t.slug}/${kind}?v=${t.version}`} alt="" loading="lazy" />;
}

function Cost({ t }: { t: TemplatePublic }) {
  return (
    <span className={classes.cost} aria-label={`${t.credit_cost} credits`}>
      <IconBolt size={14} fill="currentColor" />
      {t.credit_cost}
    </span>
  );
}

function Trending({ appId, styles }: { appId: string; styles: TemplatePublic[] }) {
  const [index, setIndex] = useState(0);
  const at = index % styles.length;
  useEffect(() => {
    if (styles.length < 2) return;
    const timer = setTimeout(() => setIndex(at + 1), TRENDING_MS);
    return () => clearTimeout(timer);
  }, [at, styles.length]);
  const t = styles[at];
  return (
    <>
      <div className={`${classes.card} ${classes.trending}`} data-testid="phone-trending" data-slug={t.slug}>
        <Cover key={t.id} appId={appId} t={t} />
        <Cost t={t} />
        <div className={classes.name}>
          <div className={classes.label}>Trending</div>
          {t.title}
        </div>
      </div>
      {styles.length > 1 && (
        <div className={classes.dots}>
          {styles.map((s, i) => (
            <button
              key={s.id}
              type="button"
              className={classes.dot}
              aria-label={`Show ${s.title}`}
              aria-current={i === at}
              onClick={() => setIndex(i)}
            />
          ))}
        </div>
      )}
    </>
  );
}

/** The catalog on a phone, laid out like the Android app's Home screen. */
export function PhonePreview({ appId, templates }: { appId: string; templates: TemplatePublic[] }) {
  const [picked, setPicked] = useState("All");
  const categories = ["All", ...new Set(templates.map(categoryOf))];
  const chip = categories.includes(picked) ? picked : "All";
  const trending = trendingOf(templates);
  const tiles =
    chip === "All" ? templates.filter((t) => !trending.includes(t)) : templates.filter((t) => categoryOf(t) === chip);
  return (
    <div>
      <div className={classes.phone} data-testid="phone-preview">
        <div className={classes.screen}>
          <div className={classes.camera} />
          <div className={classes.scroll} tabIndex={0} role="region" aria-label="Phone screen">
            <div className={classes.heading}>Pick a style</div>
            {chip === "All" && <Trending appId={appId} styles={trending} />}
            <div className={classes.chips}>
              {categories.map((c) => (
                <button key={c} type="button" className={classes.chip} aria-pressed={c === chip} onClick={() => setPicked(c)}>
                  {c}
                </button>
              ))}
            </div>
            <div className={classes.columns}>
              {tileColumns(tiles).map((column, i) => (
                <div key={i} className={classes.column}>
                  {column.map(({ template: t, aspect }) => (
                    <div
                      key={t.id}
                      className={`${classes.card} ${classes.tile}`}
                      style={{ aspectRatio: aspect }}
                      data-testid="phone-tile"
                      data-slug={t.slug}
                    >
                      <Cover appId={appId} t={t} />
                      <Cost t={t} />
                      <div className={classes.name}>{t.title}</div>
                    </div>
                  ))}
                </div>
              ))}
            </div>
          </div>
          <div className={classes.tabs} aria-hidden>
            <div className={classes.bar}>
              <span>
                <IconLayoutGrid size={22} /> Styles
              </span>
              <span>
                <IconPhoto size={22} />
              </span>
              <span>
                <IconUser size={22} />
              </span>
            </div>
          </div>
        </div>
      </div>
      <Text size="xs" c="dimmed" ta="center" mt="sm">
        A close copy of the Rangpix Home screen, not the app itself.
      </Text>
    </div>
  );
}
