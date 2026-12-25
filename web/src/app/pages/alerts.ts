import { Component, computed, inject, input, signal } from '@angular/core';
import { AlertSettings, Api, Job } from '../api';
import { errorMessage, liveData } from '../live';
import { Icon } from '../ui/icon';
import { StatusBadge } from '../ui/status-badge';
import { Toast } from '../ui/toast';

/** One test message: where it goes and whether it arrived. */
@Component({
  selector: 'app-alert-test',
  imports: [StatusBadge],
  host: { class: 'flex flex-wrap items-center gap-x-3 gap-y-1' },
  template: `
    <app-status [status]="now().status" />
    <span>Test to {{ place() }}</span>
    @if (now().lastError; as error) {
      <span class="text-soft min-w-0 break-words">{{ error }}</span>
    }
  `,
})
class AlertTest {
  readonly job = input.required<Job>();
  private readonly loaded = liveData<Job>(() => `/api/jobs/${this.job().id}`);
  protected readonly now = computed(() => this.loaded.value() ?? this.job());
  protected readonly place = computed(() =>
    (this.job().payload as { to: string }).to === 'slack' ? 'Slack' : 'email',
  );
}

/** Who hears about it when a workflow fails. */
@Component({
  selector: 'app-alert-settings',
  imports: [AlertTest, Icon],
  host: { class: 'block' },
  template: `
    <h2>Alerts</h2>
    <p class="text-soft mt-1 max-w-prose">Get a message when a workflow fails.</p>
    @if (saved(); as current) {
      <form class="panel mt-3 grid gap-5 p-5" (submit)="save($event)">
        <div class="grid items-start gap-5 lg:grid-cols-2">
          @if (current.slack && slackUrl() === undefined) {
            <div>
              <p class="font-semibold">Slack address</p>
              <span class="mt-1.5 flex min-h-10 flex-wrap items-center gap-3 font-normal">
                <span class="chip" style="--tone: var(--color-completed)">
                  <span class="dot"></span>Saved
                </span>
                <button type="button" class="button small" (click)="slackUrl.set('')">
                  <app-icon name="edit" />Change or remove
                </button>
              </span>
            </div>
          } @else {
            <label>
              Slack address
              <input
                class="field"
                type="url"
                autocomplete="off"
                spellcheck="false"
                placeholder="https://hooks.slack.com/services/…"
                #slack
                [value]="slackUrl() ?? ''"
                (input)="slackUrl.set(slack.value)"
              />
              <span class="text-soft mt-1.5 block text-sm font-normal">
                {{ current.slack ? 'Leave it empty to stop alerts in Slack.' : '' }}
                Slack calls this an incoming webhook.
                <a
                  class="link"
                  href="https://docs.slack.dev/messaging/sending-messages-using-incoming-webhooks"
                  target="_blank"
                  rel="noopener"
                  >How to make one</a
                >
              </span>
            </label>
          }
          <label>
            Email addresses
            <input
              class="field"
              placeholder="ann@example.com, bob@example.com"
              autocomplete="off"
              spellcheck="false"
              #emails
              [value]="emailText() ?? current.emails"
              [disabled]="!current.emailReady && !current.emails"
              (input)="emailText.set(emails.value)"
            />
            <span class="text-soft mt-1.5 block text-sm font-normal">
              {{
                current.emailReady
                  ? 'Separate them with commas.'
                  : "This server can't send emails yet. The README says how to set that up."
              }}
            </span>
          </label>
        </div>
        @if (problem(); as text) {
          <p role="alert" class="problem">{{ text }}</p>
        }
        <div class="flex flex-wrap items-center gap-2">
          <button class="button primary" [disabled]="busy() || !dirty()">
            <app-icon name="save" />Save alerts
          </button>
          <button
            type="button"
            class="button"
            [disabled]="busy() || dirty() || !(current.slack || current.emails)"
            (click)="test()"
          >
            <app-icon name="bell" />Send a test
          </button>
        </div>
        @if (tests().length) {
          <div class="grid gap-2">
            @for (job of tests(); track job.id) {
              <app-alert-test [job]="job" />
            }
          </div>
        }
      </form>
    } @else if (problem(); as text) {
      <p role="alert" class="problem mt-3">{{ text }}</p>
    } @else {
      <div class="skeleton mt-3 h-48" role="status" aria-label="Loading alerts"></div>
    }
  `,
})
export class AlertSettingsForm {
  private readonly api = inject(Api);
  private readonly toast = inject(Toast);

  protected readonly saved = signal<AlertSettings | undefined>(undefined);
  /** What was typed, or undefined while nothing was changed. */
  protected readonly slackUrl = signal<string | undefined>(undefined);
  protected readonly emailText = signal<string | undefined>(undefined);
  protected readonly tests = signal<Job[]>([]);
  protected readonly busy = signal(false);
  protected readonly problem = signal<string | undefined>(undefined);
  protected readonly dirty = computed(
    () => this.slackUrl() !== undefined || this.emailText() !== undefined,
  );

  constructor() {
    void this.attempt(async () => this.saved.set(await this.api.getAlerts()));
  }

  protected save(event: Event): Promise<void> {
    event.preventDefault();
    return this.attempt(async () => {
      const emails = this.emailText() ?? this.saved()!.emails;
      this.saved.set(await this.api.saveAlerts({ emails, slackUrl: this.slackUrl() }));
      this.slackUrl.set(undefined);
      this.emailText.set(undefined);
      this.tests.set([]);
      this.toast.show('Alerts saved');
    });
  }

  protected test(): Promise<void> {
    return this.attempt(async () => this.tests.set(await this.api.testAlerts()));
  }

  private async attempt(action: () => Promise<unknown>): Promise<void> {
    this.problem.set(undefined);
    this.busy.set(true);
    try {
      await action();
    } catch (error) {
      this.problem.set(errorMessage(error));
    } finally {
      this.busy.set(false);
    }
  }
}
