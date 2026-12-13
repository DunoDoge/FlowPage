import { KeyCode } from '@kit.InputKit';
import { TagCount } from '../model/Tag';
import { AppState } from '../common/AppState';
import { Pane } from '../common/Constants';
import { RailSettings } from '../common/RailSettings';
import { FlowRepository } from '../repository/FlowRepository';
import { TAG_CAP_MAX } from '../common/RailBudget';

// Rail-only tag section: picks write AppState.tagFilter so the stream
// column refilters without losing its place; the list column stays visible
// because the destination returns to the stream pane. The header toggles
// the section's collapsed state (RailSettings, persisted locally); the
// height-budget unmount in NavigationRail hides the whole section — manual
// collapse state included — and restores it unchanged when space returns.
@ComponentV2
export struct TagSection {
  // Scroll viewport cap set by the rail height budget (RailBudget); tall
  // rails keep the historical 200vp. The host unmounts the whole section
  // (header included) when the budgeted cap drops below one tag row.
  @Param maxScrollHeight: number = TAG_CAP_MAX;
  @Local appState: AppState = AppState.shared;
  @Local rail: RailSettings = RailSettings.shared;
  @Local tags: TagCount[] = [];
  @Local hovered: string = '';
  @Local pressed: string = '';
  @Local headerHovered: boolean = false;
  @Local headerPressed: boolean = false;

  aboutToAppear(): void {
    if (this.appState.libraryReady) {
      this.load();
    }
  }

  @Monitor('appState.libraryReady')
  onLibraryReady(): void {
    if (this.appState.libraryReady) {
      this.load();
    }
  }

  @Monitor('appState.refreshTick')
  onLibraryChanged(): void {
    this.load();
  }

  private async load(): Promise<void> {
    try {
      this.tags = await FlowRepository.get().listTags();
    } catch (error) {
      this.tags = [];
    }
  }

  private pick(tag: TagCount): void {
    this.appState.tagFilter = tag.name;
    this.appState.goPane(Pane.DETAIL);
  }

  build() {
    if (this.tags.length > 0) {
      Column() {
        Row() {
          Text('标签')
            .fontSize(13)
            .fontWeight(FontWeight.Medium)
            .fontColor($r('app.color.ink'))
          Blank()
          Text(`${this.tags.length}`)
            .fontSize(12)
            .fontColor($r('app.color.ink_tertiary'))
            .margin({ right: 4 })
          SymbolGlyph(this.rail.tagsCollapsed ? $r('sys.symbol.chevron_right') : $r('sys.symbol.chevron_down'))
            .fontSize(14)
            .fontColor([$r('app.color.ink_secondary')])
        }
        .width('100%')
        .height(40)
        .padding({ left: 10, right: 8 })
        .alignItems(VerticalAlign.Center)
        .backgroundColor(this.headerHovered || this.headerPressed
          ? $r('app.color.surface_alt')
          : Color.Transparent)
        .accessibilityText(this.rail.tagsCollapsed ? '展开标签' : '收起标签')
        .focusable(true)
        .onClick(() => {
          this.rail.toggleTags(getContext(this));
        })
        .onKeyEvent((event: KeyEvent) => {
          if (event.type === KeyType.Down &&
            (event.keyCode === KeyCode.KEYCODE_ENTER || event.keyCode === KeyCode.KEYCODE_SPACE)) {
            this.rail.toggleTags(getContext(this));
          }
        })
        .onHover((isHover: boolean) => {
          this.headerHovered = isHover;
        })
        .onTouch((event: TouchEvent) => {
          if (event.type === TouchType.Down) {
            this.headerPressed = true;
          } else if (event.type === TouchType.Up || event.type === TouchType.Cancel) {
            this.headerPressed = false;
          }
        })

        Divider()
          .strokeWidth(1)
          .color($r('app.color.line'))

        if (!this.rail.tagsCollapsed) {
          Scroll() {
            Column() {
              ForEach(this.tags, (tag: TagCount) => {
                Row() {
                  if (this.appState.tagFilter === tag.name) {
                    Row()
                      .width(2)
                      .height(20)
                      .backgroundColor($r('app.color.ink'))
                      .borderRadius(1)
                  }
                  Text(tag.name)
                    .fontSize(14)
                    .fontColor(this.appState.tagFilter === tag.name
                      ? $r('app.color.ink')
                      : $r('app.color.ink_secondary'))
                    .fontWeight(this.appState.tagFilter === tag.name ? FontWeight.Medium : FontWeight.Normal)
                    .margin({ left: 20 })
                    .layoutWeight(1)
                    .maxLines(1)
                    .textOverflow({ overflow: TextOverflow.Ellipsis })
                  Text(`${tag.count}`)
                    .fontSize(12)
                    .fontColor($r('app.color.ink_tertiary'))
                    .margin({ right: 12 })
                }
                .width('100%')
                .height(40)
                .alignItems(VerticalAlign.Center)
                .accessibilityText(`筛选标签${tag.name}，${tag.count} 条`)
                .focusable(true)
                .backgroundColor(this.pressed === tag.id || this.hovered === tag.id
                  ? $r('app.color.surface_alt')
                  : Color.Transparent)
                .onHover((isHover: boolean) => {
                  this.hovered = isHover ? tag.id : '';
                })
                .onTouch((event: TouchEvent) => {
                  if (event.type === TouchType.Down) {
                    this.pressed = tag.id;
                  } else if (event.type === TouchType.Up || event.type === TouchType.Cancel) {
                    this.pressed = '';
                  }
                })
                .onClick(() => {
                  this.pick(tag);
                })
              }, (tag: TagCount) => `${tag.id}|${tag.name}|${tag.count}`)
            }
            .width('100%')
          }
          .width('100%')
          .constraintSize({ maxHeight: this.maxScrollHeight })
          .scrollBar(BarState.Off)
          .edgeEffect(EdgeEffect.None)
        }
      }
      .width('100%')
    }
  }
}
