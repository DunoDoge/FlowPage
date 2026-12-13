import { NavList } from './NavList';
import { SmartViews } from './SmartViews';
import { TagSection } from './TagSection';
import { SyncSection } from './SyncSection';
import { FolderPanel } from './FolderPanel';
import { railTagScrollCap, TAG_MIN_ROW } from '../common/RailBudget';

// Docked rail (>=1000vp): destination nav on top, then the library — smart
// views, folder tree, tags and sync status. The tree keeps its internal
// scroll; the extra sections are fixed blocks around it. When the rail gets
// short, the height budget (RailBudget) shrinks then unmounts the tag
// section before the tree can lose its floor.
@ComponentV2
export struct SideNav {
  @Event onSelect: (pane: string) => void = (pane: string) => {};

  // Measured heights: rail root plus the resident blocks only. Never measure
  // the tree wrapper here — its height depends on the budgeted cap and would
  // feed back into the cap (oscillation).
  @Local railHeight: number = 0;
  @Local navHeight: number = 0;
  @Local smartHeight: number = 0;

  private tagScrollCap(): number {
    return railTagScrollCap(this.railHeight, this.navHeight, this.smartHeight);
  }

  build() {
    Column() {
      Column() {
        NavList({
          onSelect: (pane: string) => {
            this.onSelect(pane);
          }
        })
      }
      .width('100%')
      .onAreaChange((oldArea: Area, newArea: Area) => {
        if (typeof newArea.height === 'number') {
          this.navHeight = newArea.height;
        }
      })

      Column() {
        SmartViews({ collapsible: true })
      }
      .width('100%')
      .onAreaChange((oldArea: Area, newArea: Area) => {
        if (typeof newArea.height === 'number') {
          this.smartHeight = newArea.height;
        }
      })

      Column() {
        FolderPanel({
          isWide: true,
          docked: true,
          collapsible: true
        })
      }
      .width('100%')
      .layoutWeight(1)
      .clip(false)

      if (this.tagScrollCap() >= TAG_MIN_ROW) {
        TagSection({ maxScrollHeight: this.tagScrollCap() })
      }

      Divider()
        .strokeWidth(1)
        .color($r('app.color.line'))
        .margin({ top: 4 })

      SyncSection()
    }
    .width('100%')
    .height('100%')
    .backgroundColor($r('app.color.paper'))
    .border({ width: { right: 1 }, color: $r('app.color.line') })
    .onAreaChange((oldArea: Area, newArea: Area) => {
      if (typeof newArea.height === 'number') {
        this.railHeight = newArea.height;
      }
    })
  }
}
